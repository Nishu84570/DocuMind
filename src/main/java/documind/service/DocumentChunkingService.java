package documind.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentChunkingService {

    /* ==========================================
       CHUNKING CONFIGURATION
       ========================================== */

    public static final int TARGET_CHUNK_SIZE =
            2000;

    public static final int MAX_CHUNK_SIZE =
            2400;

    public static final int CHUNK_OVERLAP =
            300;

    public static final int MIN_BOUNDARY_SIZE =
            1200;

    public static final int CHUNK_SCHEMA_VERSION =
            1;

    /* ==========================================
       DEPENDENCIES
       ========================================== */

    private final LargePdfTextExtractionService
            extractionService;

    /* ==========================================
       DOCUMENT CHUNK MODEL
       ========================================== */

    public record DocumentChunk(

            String chunkId,

            String documentId,

            long chunkIndex,

            int pageNumber,

            int pageChunkIndex,

            int startOffset,

            int endOffset,

            String text,

            int characterCount,

            int schemaVersion

    ) {}

    /* ==========================================
       CHUNKING PROGRESS
       ========================================== */

    public record ChunkingProgress(

            int processedPages,

            int totalPages,

            long generatedChunks,

            long indexedCharacters,

            double progressPercentage,

            long elapsedTimeMs

    ) {}

    /* ==========================================
       CHUNKING RESULT
       ========================================== */

    public record ChunkingResult(

            String documentId,

            long fileSizeBytes,

            int totalPages,

            int pagesWithText,

            int pagesWithoutText,

            long extractedCharacters,

            long generatedChunks,

            long indexedCharacters,

            boolean hasSearchableText,

            long processingTimeMs

    ) {}

    /* ==========================================
       CALLBACK INTERFACES
       ========================================== */

    @FunctionalInterface
    public interface ChunkConsumer {

        void accept(
                DocumentChunk chunk
        ) throws IOException;
    }

    @FunctionalInterface
    public interface ProgressListener {

        void onProgress(
                ChunkingProgress progress
        );
    }

    /* ==========================================
       INTERNAL PROCESSING COUNTERS
       ========================================== */

    private static final class ChunkCounters {

        private long generatedChunks = 0;

        private long indexedCharacters = 0;
    }

    /* ==========================================
       MAIN DOCUMENT CHUNKING METHOD
       ========================================== */

    public ChunkingResult chunkDocument(

            String documentId,

            ChunkConsumer chunkConsumer,

            ProgressListener progressListener

    ) throws IOException {

        Objects.requireNonNull(

                chunkConsumer,

                "Chunk consumer is required."
        );

        long startedAt = System.nanoTime();

        ChunkCounters counters =
                new ChunkCounters();

        log.info(
                "Document chunking started."
        );

        /* ======================================
           STREAM EXTRACTED PAGES

           Each extracted page is immediately
           converted into searchable chunks.

           No complete document text list
           is maintained in this service.
           ====================================== */

        LargePdfTextExtractionService.ExtractionResult
                extractionResult =

                extractionService.extract(

                        documentId,

                        page -> processPage(

                                documentId,

                                page,

                                counters,

                                chunkConsumer
                        ),

                        progress -> {

                            if (progressListener != null) {

                                progressListener.onProgress(

                                        new ChunkingProgress(

                                                progress.processedPages(),

                                                progress.totalPages(),

                                                counters.generatedChunks,

                                                counters.indexedCharacters,

                                                progress.progressPercentage(),

                                                elapsedMillis(startedAt)
                                        )
                                );
                            }
                        }
                );

        /* ======================================
           BUILD FINAL RESULT
           ====================================== */

        long duration =
                elapsedMillis(startedAt);

        ChunkingResult result =
                new ChunkingResult(

                        documentId,

                        extractionResult.fileSizeBytes(),

                        extractionResult.totalPages(),

                        extractionResult.pagesWithText(),

                        extractionResult.pagesWithoutText(),

                        extractionResult.extractedCharacters(),

                        counters.generatedChunks,

                        counters.indexedCharacters,

                        counters.generatedChunks > 0,

                        duration
                );

        log.info(

                "Document chunking completed. "
                        + "Pages: {}, "
                        + "Chunks: {}, "
                        + "Extracted characters: {}, "
                        + "Indexed characters: {}, "
                        + "Duration: {} ms",

                result.totalPages(),

                result.generatedChunks(),

                result.extractedCharacters(),

                result.indexedCharacters(),

                duration
        );

        return result;
    }

    /* ==========================================
       PROCESS ONE EXTRACTED PAGE
       ========================================== */

    private void processPage(

            String documentId,

            LargePdfTextExtractionService.ExtractedPage
                    page,

            ChunkCounters counters,

            ChunkConsumer consumer

    ) throws IOException {

        checkInterrupted();

        if (page == null) {

            return;
        }

        String text = page.text();

        if (text == null || text.isBlank()) {

            return;
        }

        /*
         * Preserve short but meaningful content,
         * including headings, formulas and labels.
         */

        int textLength = text.length();

        int start = 0;

        int pageChunkIndex = 0;

        while (start < textLength) {

            checkInterrupted();

            /* ==================================
               STEP 1: SELECT CHUNK END
               ================================== */

            int end = chooseChunkEnd(
                    text,
                    start
            );

            if (end <= start) {

                throw new IllegalStateException(

                        "Chunk boundary did not advance."
                );
            }

            /* ==================================
               STEP 2: EXTRACT CHUNK TEXT
               ================================== */

            int contentStart = start;

            int contentEnd = end;

            while (contentStart < contentEnd) {

                int codePoint =
                        text.codePointAt(contentStart);

                if (!Character.isWhitespace(codePoint)) {

                    break;
                }

                contentStart +=
                        Character.charCount(codePoint);
            }

            while (contentEnd > contentStart) {

                int codePoint =
                        text.codePointBefore(contentEnd);

                if (!Character.isWhitespace(codePoint)) {

                    break;
                }

                contentEnd -=
                        Character.charCount(codePoint);
            }

            String chunkText =
                    text.substring(
                            contentStart,
                            contentEnd
                    );

            /* ==================================
               STEP 3: BUILD CHUNK METADATA
               ================================== */

            if (!chunkText.isBlank()) {

                String chunkId =
                        generateChunkId(

                                documentId,

                                page.pageNumber(),

                                pageChunkIndex,

                                contentStart,

                                contentEnd,

                                chunkText
                        );

                DocumentChunk chunk =
                        new DocumentChunk(

                                chunkId,

                                documentId,

                                counters.generatedChunks,

                                page.pageNumber(),

                                pageChunkIndex,

                                contentStart,

                                contentEnd,

                                chunkText,

                                chunkText.length(),

                                CHUNK_SCHEMA_VERSION
                        );

                /* ==============================
                   STEP 4: STREAM CHUNK OUTPUT
                   ============================== */

                consumer.accept(chunk);

                counters.generatedChunks++;

                counters.indexedCharacters +=
                        chunk.characterCount();

                pageChunkIndex++;
            }

            /* ==================================
               STEP 5: CHECK PAGE COMPLETION
               ================================== */

            if (end >= textLength) {

                break;
            }

            /* ==================================
               STEP 6: APPLY CONTEXT OVERLAP
               ================================== */

            int nextStart =
                    Math.max(

                            start + 1,

                            end - CHUNK_OVERLAP
                    );

            nextStart = safeBoundary(

                    text,

                    nextStart
            );

            /*
             * Prefer starting at a word boundary
             * when possible.
             */

            nextStart = adjustOverlapStart(

                    text,

                    nextStart,

                    end
            );

            /*
             * Guarantee forward progress even
             * for malformed or unusual text.
             */

            if (nextStart <= start) {

                nextStart = end;
            }

            start = nextStart;
        }
    }

    /* ==========================================
       SELECT BEST CHUNK END
       ========================================== */

    private int chooseChunkEnd(

            String text,

            int start

    ) {

        int textLength = text.length();

        int remaining =
                textLength - start;

        if (remaining <= MAX_CHUNK_SIZE) {

            return textLength;
        }

        int targetEnd =
                safeBoundary(

                        text,

                        start + TARGET_CHUNK_SIZE
                );

        int hardEnd =
                safeBoundary(

                        text,

                        Math.min(

                                textLength,

                                start + MAX_CHUNK_SIZE
                        )
                );

        int minimumEnd =
                start + MIN_BOUNDARY_SIZE;

        /* ======================================
           PRIORITY 1: PARAGRAPH BOUNDARY
           ====================================== */

        int paragraphEnd =
                findParagraphBoundary(

                        text,

                        minimumEnd,

                        targetEnd
                );

        if (paragraphEnd > start) {

            return paragraphEnd;
        }

        /* ======================================
           PRIORITY 2: SENTENCE BOUNDARY
           ====================================== */

        int sentenceEnd =
                findSentenceBoundary(

                        text,

                        minimumEnd,

                        targetEnd
                );

        if (sentenceEnd > start) {

            return sentenceEnd;
        }

        /* ======================================
           PRIORITY 3: LINE BOUNDARY
           ====================================== */

        int lineEnd =
                findLineBoundary(

                        text,

                        minimumEnd,

                        targetEnd
                );

        if (lineEnd > start) {

            return lineEnd;
        }

        /* ======================================
           PRIORITY 4: WORD BOUNDARY
           ====================================== */

        int wordEnd =
                findWordBoundary(

                        text,

                        minimumEnd,

                        targetEnd
                );

        if (wordEnd > start) {

            return wordEnd;
        }

        /* ======================================
           PRIORITY 5: FORWARD WORD BOUNDARY
           ====================================== */

        for (

                int index = targetEnd;

                index < hardEnd;

                index++

        ) {

            if (

                    Character.isWhitespace(
                            text.charAt(index)
                    )

            ) {

                return safeBoundary(

                        text,

                        index + 1
                );
            }
        }

        /* ======================================
           PRIORITY 6: SAFE HARD SPLIT
           ====================================== */

        return hardEnd;
    }

    /* ==========================================
       PARAGRAPH BOUNDARY
       ========================================== */

    private int findParagraphBoundary(

            String text,

            int minimumEnd,

            int targetEnd

    ) {

        for (

                int index = targetEnd - 2;

                index >= minimumEnd;

                index--

        ) {

            if (

                    text.charAt(index) == '\n'

                            && text.charAt(index + 1)
                            == '\n'

            ) {

                return index + 2;
            }
        }

        return -1;
    }

    /* ==========================================
       SENTENCE BOUNDARY
       ========================================== */

    private int findSentenceBoundary(

            String text,

            int minimumEnd,

            int targetEnd

    ) {

        for (

                int index = targetEnd - 1;

                index >= minimumEnd;

                index--

        ) {

            char character =
                    text.charAt(index);

            boolean sentenceEnding =

                    character == '.'

                            || character == '!'

                            || character == '?'

                            || character == '\u0964'

                            || character == '\u3002'

                            || character == '\uFF01'

                            || character == '\uFF1F';

            if (!sentenceEnding) {

                continue;
            }

            int next = index + 1;

            if (

                    next == text.length()

                            || Character.isWhitespace(
                            text.charAt(next)
                    )

            ) {

                return next;
            }
        }

        return -1;
    }

    /* ==========================================
       LINE BOUNDARY
       ========================================== */

    private int findLineBoundary(

            String text,

            int minimumEnd,

            int targetEnd

    ) {

        for (

                int index = targetEnd - 1;

                index >= minimumEnd;

                index--

        ) {

            if (text.charAt(index) == '\n') {

                return index + 1;
            }
        }

        return -1;
    }

    /* ==========================================
       WORD BOUNDARY
       ========================================== */

    private int findWordBoundary(

            String text,

            int minimumEnd,

            int targetEnd

    ) {

        for (

                int index = targetEnd - 1;

                index >= minimumEnd;

                index--

        ) {

            if (

                    Character.isWhitespace(
                            text.charAt(index)
                    )

            ) {

                return index + 1;
            }
        }

        return -1;
    }

    /* ==========================================
       ADJUST OVERLAP START
       ========================================== */

    private int adjustOverlapStart(

            String text,

            int proposedStart,

            int previousEnd

    ) {

        if (proposedStart <= 0) {

            return 0;
        }

        if (

                Character.isWhitespace(

                        text.codePointBefore(
                                proposedStart
                        )
                )

        ) {

            return proposedStart;
        }

        int minimumStart =
                Math.max(

                        0,

                        proposedStart - 80
                );

        for (

                int index = proposedStart - 1;

                index >= minimumStart;

                index--

        ) {

            if (

                    Character.isWhitespace(
                            text.charAt(index)
                    )

            ) {

                int boundary =
                        safeBoundary(

                                text,

                                index + 1
                        );

                if (boundary < previousEnd) {

                    return boundary;
                }
            }
        }

        return proposedStart;
    }

    /* ==========================================
       UNICODE-SAFE BOUNDARY

       Avoid splitting UTF-16 surrogate pairs.
       ========================================== */

    private int safeBoundary(

            String text,

            int index

    ) {

        int bounded =
                Math.max(

                        0,

                        Math.min(

                                index,

                                text.length()
                        )
                );

        if (

                bounded > 0

                        && bounded < text.length()

                        && Character.isHighSurrogate(

                        text.charAt(bounded - 1)
                )

                        && Character.isLowSurrogate(

                        text.charAt(bounded)
                )

        ) {

            bounded--;
        }

        return bounded;
    }

    /* ==========================================
       DETERMINISTIC CHUNK IDENTIFIER
       ========================================== */

    private String generateChunkId(

            String documentId,

            int pageNumber,

            int pageChunkIndex,

            int startOffset,

            int endOffset,

            String text

    ) {

        try {

            MessageDigest digest =
                    MessageDigest.getInstance(
                            "SHA-256"
                    );

            String metadata =

                    CHUNK_SCHEMA_VERSION

                            + "|"

                            + documentId

                            + "|"

                            + pageNumber

                            + "|"

                            + pageChunkIndex

                            + "|"

                            + startOffset

                            + "|"

                            + endOffset

                            + "|";

            digest.update(

                    metadata.getBytes(
                            StandardCharsets.UTF_8
                    )
            );

            digest.update(

                    text.getBytes(
                            StandardCharsets.UTF_8
                    )
            );

            return HexFormat.of()
                    .formatHex(digest.digest());

        } catch (NoSuchAlgorithmException exception) {

            throw new IllegalStateException(

                    "SHA-256 is unavailable.",

                    exception
            );
        }
    }

    /* ==========================================
       INTERRUPT CHECK
       ========================================== */

    private void checkInterrupted()
            throws IOException {

        if (

                Thread.currentThread()
                        .isInterrupted()

        ) {

            throw new IOException(

                    "Document chunking cancelled."
            );
        }
    }

    /* ==========================================
       PERFORMANCE UTILITY
       ========================================== */

    private long elapsedMillis(

            long startedAt

    ) {

        return TimeUnit.NANOSECONDS.toMillis(

                System.nanoTime() - startedAt
        );
    }
}