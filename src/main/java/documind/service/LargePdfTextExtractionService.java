package documind.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.Writer;

import java.nio.file.Files;
import java.nio.file.Path;

import java.text.Normalizer;

import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;


@Slf4j
@Service
@RequiredArgsConstructor
public class LargePdfTextExtractionService {

    /* ==========================================
       CONFIGURATION
       ========================================== */

    private static final int MAX_CONCURRENT_EXTRACTIONS = 2;

    private static final int MAX_PAGE_CHARACTERS = 250_000;

    private static final int MAX_DOCUMENT_PAGES = 50_000;

    private static final long MAX_TOTAL_CHARACTERS =
            50_000_000L;

    private static final int MIN_MEANINGFUL_CHARACTERS = 10;

    private static final int INITIAL_BUFFER_CAPACITY = 8192;

    private static final long EXTRACTION_SLOT_TIMEOUT_SECONDS = 5;

    private static final Pattern TRAILING_LINE_WHITESPACE =
            Pattern.compile("[ \\t]+\\n");

    private static final Pattern EXCESSIVE_NEWLINES =
            Pattern.compile("\\n{4,}");

    private final Semaphore extractionSlots =
            new Semaphore(
                    MAX_CONCURRENT_EXTRACTIONS,
                    true
            );


    /* ==========================================
       DEPENDENCIES
       ========================================== */

    private final StoredPdfAccessService storedPdfAccessService;


    /* ==========================================
       EXTRACTED PAGE
       ========================================== */

    public record ExtractedPage(

            int pageNumber,

            String text,

            int characterCount,

            boolean hasMeaningfulText

    ) {}


    /* ==========================================
       EXTRACTION PROGRESS
       ========================================== */

    public record ExtractionProgress(

            int processedPages,

            int totalPages,

            int pagesWithText,

            long extractedCharacters,

            double progressPercentage,

            long elapsedTimeMs

    ) {}


    /* ==========================================
       EXTRACTION RESULT
       ========================================== */

    public record ExtractionResult(

            String documentId,

            long fileSizeBytes,

            int totalPages,

            int pagesWithText,

            int pagesWithoutText,

            long extractedCharacters,

            boolean hasSearchableText,

            long extractionTimeMs

    ) {}


    /* ==========================================
       CALLBACK INTERFACES
       ========================================== */

    @FunctionalInterface
    public interface PageConsumer {

        void accept(
                ExtractedPage page
        ) throws IOException;
    }


    @FunctionalInterface
    public interface ProgressListener {

        void onProgress(
                ExtractionProgress progress
        );
    }


    /* ==========================================
       MAIN EXTRACTION METHOD

       Single-pass extraction with bounded
       page-level output buffering.
       ========================================== */

    public ExtractionResult extract(

            String documentId,

            PageConsumer pageConsumer,

            ProgressListener progressListener

    ) throws IOException {

        long startedAt = System.nanoTime();

        if (pageConsumer == null) {

            throw new IllegalArgumentException(
                    "Page consumer is required."
            );
        }

        Path documentPath =
                storedPdfAccessService.resolveDocument(
                        documentId
                );

        long fileSize = Files.size(documentPath);

        boolean acquired = false;

        try {

            /* ==================================
               STEP 1: CONCURRENCY CONTROL
               ================================== */

            acquired = extractionSlots.tryAcquire(

                    EXTRACTION_SLOT_TIMEOUT_SECONDS,

                    TimeUnit.SECONDS
            );

            if (!acquired) {

                throw new ResponseStatusException(

                        HttpStatus.TOO_MANY_REQUESTS,

                        "Document extraction is busy. "
                                + "Please try again."
                );
            }

            checkInterrupted();


            /* ==================================
               STEP 2: LOAD PDF

               Use file-based input and disk-backed
               scratch stream storage.
               ================================== */

            try (

                    PDDocument document =
                            Loader.loadPDF(

                                    documentPath.toFile(),

                                    IOUtils.createTempFileOnlyStreamCache()
                            )

            ) {

                /* ==============================
                   STEP 3: VALIDATE DOCUMENT
                   ============================== */

                validateDocument(document);

                int totalPages =
                        document.getNumberOfPages();

                log.info(

                        "Large PDF extraction started. "
                                + "Bytes: {}, Pages: {}, "
                                + "Mode: SINGLE_PASS, "
                                + "Scratch cache: TEMP_FILE",

                        fileSize,

                        totalPages
                );


                /* ==============================
                   STEP 4: INITIALIZE STATE
                   ============================== */

                ExtractionState state =
                        new ExtractionState(

                                totalPages,

                                pageConsumer,

                                progressListener,

                                startedAt
                        );

                publishProgress(

                        progressListener,

                        0,

                        totalPages,

                        0,

                        0,

                        startedAt
                );


                /* ==============================
                   STEP 5: INITIALIZE PAGE BUFFER
                   ============================== */

                BoundedTextWriter writer =
                        new BoundedTextWriter(
                                MAX_PAGE_CHARACTERS
                        );


                /* ==============================
                   STEP 6: CONFIGURE SINGLE-PASS
                   TEXT EXTRACTION
                   ============================== */

                StreamingPageTextStripper stripper =
                        new StreamingPageTextStripper(

                                writer,

                                state
                        );

                stripper.setSortByPosition(true);

                stripper.setLineSeparator("\n");

                stripper.setWordSeparator(" ");

                stripper.setPageStart("");

                stripper.setPageEnd("");

                stripper.setStartPage(1);

                stripper.setEndPage(totalPages);


                /* ==============================
                   STEP 7: SINGLE DOCUMENT PASS

                   No repeated writeText calls.
                   ============================== */

                checkInterrupted();

                stripper.writeText(

                        document,

                        writer
                );


                /* ==============================
                   STEP 8: HANDLE REMAINING
                   BLANK PAGES

                   PDFBox may skip pages without
                   content streams.
                   ============================== */

                state.completeRemainingPages();

                checkInterrupted();


                /* ==============================
                   STEP 9: VERIFY FINAL COUNTERS
                   ============================== */

                state.verifyCompletion();


                /* ==============================
                   STEP 10: BUILD FINAL RESULT
                   ============================== */

                long duration =
                        elapsedMillis(startedAt);

                ExtractionResult result =
                        new ExtractionResult(

                                documentId,

                                fileSize,

                                totalPages,

                                state.pagesWithText,

                                state.pagesWithoutText,

                                state.extractedCharacters,

                                state.pagesWithText > 0,

                                duration
                        );

                log.info(

                        "Large PDF extraction completed. "
                                + "Mode: SINGLE_PASS, "
                                + "Pages: {}, "
                                + "Text pages: {}, "
                                + "Non-text pages: {}, "
                                + "Characters: {}, "
                                + "Duration: {} ms",

                        totalPages,

                        state.pagesWithText,

                        state.pagesWithoutText,

                        state.extractedCharacters,

                        duration
                );

                return result;
            }

        } catch (InvalidPasswordException exception) {

            throw new ResponseStatusException(

                    HttpStatus.UNPROCESSABLE_ENTITY,

                    "Password-protected PDFs are "
                            + "not currently supported.",

                    exception
            );

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw new IOException(

                    "PDF extraction interrupted.",

                    exception
            );

        } finally {

            if (acquired) {

                extractionSlots.release();
            }
        }
    }


    /* ==========================================
       SINGLE-PASS PDF TEXT STRIPPER

       PDFBox traverses the document once.

       Each processed page is emitted immediately
       to the existing page consumer.
       ========================================== */

    private final class StreamingPageTextStripper
            extends PDFTextStripper {

        private final BoundedTextWriter pageWriter;

        private final ExtractionState state;


        private StreamingPageTextStripper(

                BoundedTextWriter pageWriter,

                ExtractionState state

        ) throws IOException {

            super();

            this.pageWriter = pageWriter;

            this.state = state;
        }


        @Override
        public void processPage(

                PDPage page

        ) throws IOException {

            checkInterrupted();

            int currentPageNumber =
                    getCurrentPageNo();

            if (

                    currentPageNumber <= 0

                            || currentPageNumber
                            > state.totalPages

            ) {

                throw new IOException(
                        "Invalid PDF page number encountered."
                );
            }


            /* ==================================
               Preserve skipped blank pages.
               ================================== */

            state.emitMissingPagesBefore(
                    currentPageNumber
            );


            /* ==================================
               Reject duplicate or out-of-order
               page callbacks.
               ================================== */

            if (

                    currentPageNumber
                            != state.processedPages + 1

            ) {

                throw new IOException(
                        "Unexpected PDF page extraction order."
                );
            }


            /* ==================================
               Reset only the page output buffer.
               ================================== */

            pageWriter.reset();


            /* ==================================
               Let PDFBox extract the current page.
               ================================== */

            super.processPage(page);

            checkInterrupted();


            /* ==================================
               Normalize and emit page text.
               ================================== */

            String text =
                    normalizeText(
                            pageWriter.getText()
                    );

            state.emitPage(

                    currentPageNumber,

                    text
            );


            /* ==================================
               Release accumulated page text.
               ================================== */

            pageWriter.reset();
        }
    }


    /* ==========================================
       EXTRACTION STATE

       Tracks document-wide counters without
       storing the entire extracted document.
       ========================================== */

    private final class ExtractionState {

        private final int totalPages;

        private final PageConsumer pageConsumer;

        private final ProgressListener progressListener;

        private final long startedAt;

        private int processedPages;

        private int pagesWithText;

        private int pagesWithoutText;

        private long extractedCharacters;


        private ExtractionState(

                int totalPages,

                PageConsumer pageConsumer,

                ProgressListener progressListener,

                long startedAt

        ) {

            this.totalPages = totalPages;

            this.pageConsumer = pageConsumer;

            this.progressListener = progressListener;

            this.startedAt = startedAt;

            this.processedPages = 0;

            this.pagesWithText = 0;

            this.pagesWithoutText = 0;

            this.extractedCharacters = 0;
        }


        /* ======================================
           EMIT SKIPPED BLANK PAGES
           ====================================== */

        private void emitMissingPagesBefore(

                int currentPageNumber

        ) throws IOException {

            while (

                    processedPages + 1
                            < currentPageNumber

            ) {

                checkInterrupted();

                emitPage(

                        processedPages + 1,

                        ""
                );
            }
        }


        /* ======================================
           EMIT SINGLE PAGE
           ====================================== */

        private void emitPage(

                int pageNumber,

                String text

        ) throws IOException {

            checkInterrupted();

            if (

                    pageNumber != processedPages + 1

                            || pageNumber > totalPages

            ) {

                throw new IOException(
                        "Invalid page sequence during extraction."
                );
            }

            String safeText =
                    text == null ? "" : text;

            int characterCount =
                    safeText.length();


            /* ==================================
               NORMALIZED PAGE SAFETY LIMIT
               ================================== */

            if (

                    characterCount
                            > MAX_PAGE_CHARACTERS

            ) {

                throw new ResponseStatusException(

                        HttpStatus.UNPROCESSABLE_ENTITY,

                        "A PDF page exceeds the "
                                + "supported text limit."
                );
            }


            /* ==================================
               DOCUMENT-WIDE TEXT SAFETY LIMIT
               ================================== */

            if (

                    characterCount
                            > MAX_TOTAL_CHARACTERS
                            - extractedCharacters

            ) {

                throw new ResponseStatusException(

                        HttpStatus.UNPROCESSABLE_ENTITY,

                        "Document exceeds the supported "
                                + "extracted text limit."
                );
            }

            boolean meaningful =
                    hasMeaningfulText(safeText);

            ExtractedPage extractedPage =
                    new ExtractedPage(

                            pageNumber,

                            safeText,

                            characterCount,

                            meaningful
                    );


            /* ==================================
               STREAM PAGE TO DOWNSTREAM CONSUMER

               Existing DocumentChunkingService
               callback contract is preserved.
               ================================== */

            pageConsumer.accept(extractedPage);

            checkInterrupted();


            /* ==================================
               UPDATE COUNTERS AFTER SUCCESSFUL
               PAGE CONSUMPTION
               ================================== */

            extractedCharacters += characterCount;

            processedPages++;

            if (meaningful) {

                pagesWithText++;

            } else {

                pagesWithoutText++;
            }


            /* ==================================
               REPORT ACTUAL EXTRACTION PROGRESS
               ================================== */

            publishProgress(

                    progressListener,

                    processedPages,

                    totalPages,

                    pagesWithText,

                    extractedCharacters,

                    startedAt
            );
        }


        /* ======================================
           HANDLE TRAILING BLANK PAGES
           ====================================== */

        private void completeRemainingPages()
                throws IOException {

            while (processedPages < totalPages) {

                checkInterrupted();

                emitPage(

                        processedPages + 1,

                        ""
                );
            }
        }


        /* ======================================
           FINAL STATE VALIDATION
           ====================================== */

        private void verifyCompletion()
                throws IOException {

            if (processedPages != totalPages) {

                throw new IOException(
                        "PDF extraction completed with "
                                + "an invalid processed page count."
                );
            }

            if (

                    pagesWithText + pagesWithoutText
                            != totalPages

            ) {

                throw new IOException(
                        "PDF extraction page counters "
                                + "are inconsistent."
                );
            }

            if (

                    extractedCharacters < 0

                            || extractedCharacters
                            > MAX_TOTAL_CHARACTERS

            ) {

                throw new IOException(
                        "PDF extraction character count "
                                + "is invalid."
                );
            }
        }
    }


    /* ==========================================
       DOCUMENT VALIDATION
       ========================================== */

    private void validateDocument(

            PDDocument document

    ) {

        int pageCount =
                document.getNumberOfPages();

        if (pageCount <= 0) {

            throw new ResponseStatusException(

                    HttpStatus.UNPROCESSABLE_ENTITY,

                    "PDF contains no pages."
            );
        }

        if (pageCount > MAX_DOCUMENT_PAGES) {

            throw new ResponseStatusException(

                    HttpStatus.UNPROCESSABLE_ENTITY,

                    "PDF exceeds the supported "
                            + "page count limit."
            );
        }

        if (

                !document
                        .getCurrentAccessPermission()
                        .canExtractContent()

        ) {

            throw new ResponseStatusException(

                    HttpStatus.FORBIDDEN,

                    "Text extraction is restricted "
                            + "for this PDF."
            );
        }
    }


    /* ==========================================
       TEXT NORMALIZATION

       Preserve existing normalization semantics.
       Reuse compiled regular expressions.
       ========================================== */

    private String normalizeText(

            String rawText

    ) throws IOException {

        checkInterrupted();

        if (rawText == null || rawText.isBlank()) {

            return "";
        }

        String normalized =
                Normalizer.normalize(

                        rawText,

                        Normalizer.Form.NFC
                );

        normalized = normalized

                .replace("\r\n", "\n")

                .replace('\r', '\n')

                .replace('\u00A0', ' ')

                .replace("\u0000", "");

        StringBuilder cleaned =
                new StringBuilder(
                        normalized.length()
                );

        int processedCodePoints = 0;

        for (

                int index = 0;

                index < normalized.length();

        ) {

            if ((processedCodePoints++ & 4095) == 0) {

                checkInterrupted();
            }

            int codePoint =
                    normalized.codePointAt(index);

            index += Character.charCount(codePoint);

            if (

                    Character.isISOControl(codePoint)

                            && codePoint != '\n'

                            && codePoint != '\t'

            ) {

                continue;
            }

            cleaned.appendCodePoint(codePoint);
        }

        String result =
                TRAILING_LINE_WHITESPACE

                        .matcher(cleaned)

                        .replaceAll("\n");

        result =
                EXCESSIVE_NEWLINES

                        .matcher(result)

                        .replaceAll("\n\n\n");

        checkInterrupted();

        return result.strip();
    }


    /* ==========================================
       MEANINGFUL TEXT DETECTION

       Preserve the previous minimum threshold.
       ========================================== */

    private boolean hasMeaningfulText(

            String text

    ) {

        if (text == null || text.isBlank()) {

            return false;
        }

        int meaningfulCharacters = 0;

        for (

                int index = 0;

                index < text.length();

        ) {

            int codePoint =
                    text.codePointAt(index);

            index += Character.charCount(codePoint);

            if (Character.isLetterOrDigit(codePoint)) {

                meaningfulCharacters++;

                if (

                        meaningfulCharacters
                                >= MIN_MEANINGFUL_CHARACTERS

                ) {

                    return true;
                }
            }
        }

        return false;
    }


    /* ==========================================
       PROGRESS REPORTING
       ========================================== */

    private void publishProgress(

            ProgressListener listener,

            int processedPages,

            int totalPages,

            int pagesWithText,

            long extractedCharacters,

            long startedAt

    ) {

        if (listener == null) {

            return;
        }

        double percentage =

                totalPages == 0

                        ? 0.0

                        : processedPages
                                * 100.0
                                / totalPages;

        listener.onProgress(

                new ExtractionProgress(

                        processedPages,

                        totalPages,

                        pagesWithText,

                        extractedCharacters,

                        percentage,

                        elapsedMillis(startedAt)
                )
        );
    }


    /* ==========================================
       INTERRUPTION CHECK
       ========================================== */

    private static void checkInterrupted()
            throws IOException {

        if (

                Thread.currentThread()
                        .isInterrupted()

        ) {

            throw new IOException(
                    "PDF extraction cancelled."
            );
        }
    }


    /* ==========================================
       PERFORMANCE UTILITY
       ========================================== */

    private static long elapsedMillis(

            long startedAt

    ) {

        return TimeUnit.NANOSECONDS.toMillis(

                System.nanoTime() - startedAt
        );
    }


    /* ==========================================
       BOUNDED REUSABLE PAGE WRITER

       Limits extracted output characters per page.

       This does not impose a hard limit on all
       internal PDFBox memory allocations.
       ========================================== */

    private static final class BoundedTextWriter
            extends Writer {

        private final int maxCharacters;

        private final StringBuilder buffer;


        private BoundedTextWriter(

                int maxCharacters

        ) {

            this.maxCharacters = maxCharacters;

            this.buffer =
                    new StringBuilder(
                            INITIAL_BUFFER_CAPACITY
                    );
        }


        /* ======================================
           CAPACITY VALIDATION
           ====================================== */

        private void ensureCapacity(

                int additionalCharacters

        ) throws IOException {

            checkInterrupted();

            if (

                    additionalCharacters
                            > maxCharacters - buffer.length()

            ) {

                throw new ResponseStatusException(

                        HttpStatus.UNPROCESSABLE_ENTITY,

                        "A PDF page exceeds the "
                                + "supported text limit."
                );
            }
        }


        /* ======================================
           CHARACTER ARRAY WRITE
           ====================================== */

        @Override
        public void write(

                char[] characters,

                int offset,

                int length

        ) throws IOException {

            Objects.checkFromIndexSize(

                    offset,

                    length,

                    characters.length
            );

            ensureCapacity(length);

            buffer.append(

                    characters,

                    offset,

                    length
            );
        }


        /* ======================================
           STRING WRITE

           Avoid unnecessary intermediate
           character array allocation.
           ====================================== */

        @Override
        public void write(

                String text,

                int offset,

                int length

        ) throws IOException {

            Objects.requireNonNull(text);

            Objects.checkFromIndexSize(

                    offset,

                    length,

                    text.length()
            );

            ensureCapacity(length);

            buffer.append(

                    text,

                    offset,

                    offset + length
            );
        }


        /* ======================================
           SINGLE CHARACTER WRITE
           ====================================== */

        @Override
        public void write(

                int character

        ) throws IOException {

            ensureCapacity(1);

            buffer.append(
                    (char) character
            );
        }


        /* ======================================
           GET CURRENT PAGE TEXT
           ====================================== */

        private String getText() {

            return buffer.toString();
        }


        /* ======================================
           RESET PAGE BUFFER

           Reuse allocated capacity across pages.
           ====================================== */

        private void reset() {

            buffer.setLength(0);
        }


        @Override
        public void flush() {

            // No external resource to flush.
        }


        @Override
        public void close() {

            buffer.setLength(0);
        }
    }
}