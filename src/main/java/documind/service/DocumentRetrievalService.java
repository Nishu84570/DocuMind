package documind.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.security.authentication
        .AnonymousAuthenticationToken;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context
        .SecurityContextHolder;

import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;

import java.nio.charset.StandardCharsets;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import java.text.Normalizer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import java.util.concurrent.TimeUnit;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentRetrievalService {

    /* ==========================================
       RETRIEVAL CONFIGURATION
       ========================================== */

    private static final int MAX_QUESTION_LENGTH = 4000;

    private static final int MAX_SEARCH_TERMS = 24;

    private static final int MAX_TERM_LENGTH = 64;

    private static final int MAX_CANDIDATES = 40;

    private static final int MAX_SELECTED_CHUNKS = 12;

    private static final int MAX_CONTEXT_CHARACTERS =
            24_000;

    private static final int MAX_CHUNKS_PER_PAGE = 4;

    private static final double MAX_DUPLICATE_SIMILARITY =
            0.85;

    /* ==========================================
       DEPENDENCIES
       ========================================== */

    private final JdbcTemplate jdbcTemplate;

    private final DocumentIndexService
            documentIndexService;

    /* ==========================================
       TOKENIZATION
       ========================================== */

    private static final Pattern TOKEN_PATTERN =
            Pattern.compile(
                    "[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N}_]*"
            );

    /* ==========================================
       COMMON QUESTION STOP WORDS
       ========================================== */

    private static final Set<String> STOP_WORDS =
            Set.of(

                    "a", "an", "the",

                    "is", "am", "are", "was", "were",

                    "be", "been", "being",

                    "of", "to", "in", "on", "at",

                    "for", "from", "by", "with",

                    "and", "or", "but",

                    "it", "its", "this", "that",

                    "these", "those",

                    "what", "which", "who", "whom",

                    "when", "where", "why", "how",

                    "can", "could", "would", "should",

                    "do", "does", "did",

                    "have", "has", "had",

                    "me", "my", "you", "your",

                    "please", "tell", "explain",

                    "describe", "give", "show",

                    "about", "according",

                    "document", "pdf", "file",

                    "kya", "hai", "hain",

                    "ka", "ki", "ke",

                    "ko", "se", "mai", "mein",

                    "aur", "batao", "samjhao"
            );

    /* ==========================================
       RETRIEVAL STRATEGIES
       ========================================== */

    public enum RetrievalStrategy {

        FULL_TEXT_SEARCH,

        DOCUMENT_OVERVIEW,

        NO_RELEVANT_CONTEXT
    }

    /* ==========================================
       RETRIEVED CHUNK MODEL
       ========================================== */

    public record RetrievedChunk(

            String chunkId,

            long chunkIndex,

            int pageNumber,

            int pageChunkIndex,

            int startOffset,

            int endOffset,

            String text,

            int characterCount,

            double relevanceScore

    ) {}

    /* ==========================================
       SOURCE REFERENCE
       ========================================== */

    public record SourceReference(

            int pageNumber,

            int selectedChunks

    ) {}

    /* ==========================================
       RETRIEVAL RESULT
       ========================================== */

    public record RetrievalResult(

            String documentId,

            String question,

            RetrievalStrategy strategy,

            List<String> searchTerms,

            List<RetrievedChunk> chunks,

            List<SourceReference> sources,

            String context,

            int candidateCount,

            int selectedChunkCount,

            int contextCharacters,

            int totalDocumentPages,

            long totalDocumentChunks,

            boolean relevantContextFound,

            long retrievalTimeMs

    ) {}

    /* ==========================================
       SQL: FULL-TEXT SEARCH

       Every search is scoped to:
       - Authenticated owner
       - Prepared document
       - Schema version
       - READY status
       ========================================== */

    private static final String SEARCH_SQL = """
            WITH search_query AS (
                SELECT to_tsquery(
                    'simple'::regconfig,
                    ?
                ) AS query
            )
            SELECT
                c.chunk_id,
                c.chunk_index,
                c.page_number,
                c.page_chunk_index,
                c.start_offset,
                c.end_offset,
                c.content,
                c.character_count,
                ts_rank_cd(
                    c.search_vector,
                    q.query,
                    32
                ) AS relevance_score

            FROM document_chunks c

            JOIN document_indexes i
                ON i.id = c.index_id

            CROSS JOIN search_query q

            WHERE i.id = ?
              AND i.owner_key = ?
              AND i.document_id = ?
              AND i.schema_version = ?
              AND i.status = 'READY'
              AND c.schema_version = i.schema_version
              AND c.search_vector @@ q.query

            ORDER BY
                relevance_score DESC,
                c.page_number ASC,
                c.chunk_index ASC

            LIMIT ?
            """;

    /* ==========================================
       SQL: DOCUMENT OVERVIEW

       Select representative chunks distributed
       across the document.

       This is not exhaustive summarization.
       ========================================== */

    private static final String OVERVIEW_SQL = """
            WITH eligible_chunks AS (
                SELECT
                    c.chunk_id,
                    c.chunk_index,
                    c.page_number,
                    c.page_chunk_index,
                    c.start_offset,
                    c.end_offset,
                    c.content,
                    c.character_count,
                    NTILE(12) OVER (
                        ORDER BY c.chunk_index
                    ) AS section_number

                FROM document_chunks c

                JOIN document_indexes i
                    ON i.id = c.index_id

                WHERE i.id = ?
                  AND i.owner_key = ?
                  AND i.document_id = ?
                  AND i.schema_version = ?
                  AND i.status = 'READY'
                  AND c.schema_version = i.schema_version
            )

            SELECT DISTINCT ON (section_number)
                chunk_id,
                chunk_index,
                page_number,
                page_chunk_index,
                start_offset,
                end_offset,
                content,
                character_count,
                CAST(0 AS DOUBLE PRECISION)
                    AS relevance_score

            FROM eligible_chunks

            ORDER BY
                section_number,
                chunk_index

            LIMIT ?
            """;

    /* ==========================================
       MAIN RETRIEVAL METHOD
       ========================================== */

    public RetrievalResult retrieve(

            String documentId,

            String question

    ) throws IOException {

        long startedAt = System.nanoTime();

        checkInterrupted();

        String normalizedQuestion =
                validateQuestion(question);

        String ownerKey =
                currentOwnerKey();

        /*
         * This method also validates ownership
         * of the original stored PDF.
         */

        DocumentIndexService.DocumentIndex index =
                documentIndexService.getReadyIndex(
                        documentId
                );

        List<String> searchTerms =
                extractSearchTerms(
                        normalizedQuestion
                );

        RetrievalStrategy strategy;

        List<RetrievedChunk> candidates;

        /* ======================================
           STEP 1: SELECT RETRIEVAL STRATEGY
           ====================================== */

        if (isOverviewQuestion(normalizedQuestion)) {

            strategy =
                    RetrievalStrategy.DOCUMENT_OVERVIEW;

            candidates =
                    retrieveOverview(
                            index,
                            ownerKey
                    );

        } else if (searchTerms.isEmpty()) {

            strategy =
                    RetrievalStrategy.NO_RELEVANT_CONTEXT;

            candidates = List.of();

        } else {

            strategy =
                    RetrievalStrategy.FULL_TEXT_SEARCH;

            candidates =
                    searchRelevantChunks(

                            index,

                            ownerKey,

                            searchTerms
                    );
        }

        checkInterrupted();

        /* ======================================
           STEP 2: SELECT CONTEXT CHUNKS
           ====================================== */

        List<RetrievedChunk> selectedChunks =
                selectChunks(candidates);

        if (selectedChunks.isEmpty()) {

            strategy =
                    RetrievalStrategy.NO_RELEVANT_CONTEXT;
        }

        /* ======================================
           STEP 3: BUILD BOUNDED CONTEXT
           ====================================== */

        ContextBuildResult contextResult =
                buildContext(

                        selectedChunks,

                        strategy,

                        index.totalPages()
                );

        List<RetrievedChunk> includedChunks =
                contextResult.includedChunks();

        /* ======================================
           STEP 4: BUILD SOURCE REFERENCES
           ====================================== */

        List<SourceReference> sources =
                buildSourceReferences(
                        includedChunks
                );

        long duration =
                elapsedMillis(startedAt);

        RetrievalResult result =
                new RetrievalResult(

                        documentId,

                        normalizedQuestion,

                        strategy,

                        List.copyOf(searchTerms),

                        List.copyOf(includedChunks),

                        List.copyOf(sources),

                        contextResult.context(),

                        candidates.size(),

                        includedChunks.size(),

                        contextResult.context().length(),

                        index.totalPages(),

                        index.totalChunks(),

                        !includedChunks.isEmpty(),

                        duration
                );

        log.info(

                "Document retrieval completed. "
                        + "Strategy: {}, "
                        + "Candidates: {}, "
                        + "Selected: {}, "
                        + "Context characters: {}, "
                        + "Duration: {} ms",

                result.strategy(),

                result.candidateCount(),

                result.selectedChunkCount(),

                result.contextCharacters(),

                result.retrievalTimeMs()
        );

        return result;
    }

    /* ==========================================
       FULL-TEXT SEARCH
       ========================================== */

    private List<RetrievedChunk> searchRelevantChunks(

            DocumentIndexService.DocumentIndex index,

            String ownerKey,

            List<String> searchTerms

    ) {

        String searchQuery =
                buildTsQuery(searchTerms);

        if (searchQuery.isBlank()) {

            return List.of();
        }

        return jdbcTemplate.query(

                SEARCH_SQL,

                (rs, rowNumber) -> new RetrievedChunk(

                        rs.getString("chunk_id"),

                        rs.getLong("chunk_index"),

                        rs.getInt("page_number"),

                        rs.getInt("page_chunk_index"),

                        rs.getInt("start_offset"),

                        rs.getInt("end_offset"),

                        rs.getString("content"),

                        rs.getInt("character_count"),

                        rs.getDouble("relevance_score")
                ),

                searchQuery,

                index.indexId(),

                ownerKey,

                index.documentId(),

                index.schemaVersion(),

                MAX_CANDIDATES
        );
    }

    /* ==========================================
       DOCUMENT OVERVIEW RETRIEVAL
       ========================================== */

    private List<RetrievedChunk> retrieveOverview(

            DocumentIndexService.DocumentIndex index,

            String ownerKey

    ) {

        return jdbcTemplate.query(

                OVERVIEW_SQL,

                (rs, rowNumber) -> new RetrievedChunk(

                        rs.getString("chunk_id"),

                        rs.getLong("chunk_index"),

                        rs.getInt("page_number"),

                        rs.getInt("page_chunk_index"),

                        rs.getInt("start_offset"),

                        rs.getInt("end_offset"),

                        rs.getString("content"),

                        rs.getInt("character_count"),

                        rs.getDouble("relevance_score")
                ),

                index.indexId(),

                ownerKey,

                index.documentId(),

                index.schemaVersion(),

                MAX_SELECTED_CHUNKS
        );
    }

    /* ==========================================
       QUESTION VALIDATION
       ========================================== */

    private String validateQuestion(
            String question
    ) {

        if (question == null || question.isBlank()) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "A document question is required."
            );
        }

        if (question.length() > MAX_QUESTION_LENGTH) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Question exceeds the supported "
                            + "length limit."
            );
        }

        String normalized =
                Normalizer.normalize(

                        question,

                        Normalizer.Form.NFC
                ).strip();

        if (normalized.length() > MAX_QUESTION_LENGTH) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Normalized question is too long."
            );
        }

        return normalized;
    }

    /* ==========================================
       SEARCH TERM EXTRACTION
       ========================================== */

    private List<String> extractSearchTerms(

            String question

    ) {

        String normalized =
                question.toLowerCase(Locale.ROOT);

        Matcher matcher =
                TOKEN_PATTERN.matcher(normalized);

        Set<String> terms =
                new LinkedHashSet<>();

        while (matcher.find()) {

            String term =
                    matcher.group();

            if (term.length() > MAX_TERM_LENGTH) {

                continue;
            }

            if (STOP_WORDS.contains(term)) {

                continue;
            }

            terms.add(term);

            if (terms.size() >= MAX_SEARCH_TERMS) {

                break;
            }
        }

        return new ArrayList<>(terms);
    }

    /* ==========================================
       BUILD SAFE POSTGRESQL TSQUERY

       OR-based matching improves recall.

       Tokens are restricted to letters,
       combining marks, numbers and underscores.

       User input is passed as a JDBC parameter.
       ========================================== */

    private String buildTsQuery(

            List<String> searchTerms

    ) {

        List<String> safeTerms =
                new ArrayList<>();

        for (String term : searchTerms) {

            if (

                    term == null

                            || term.isBlank()

                            || !TOKEN_PATTERN
                            .matcher(term)
                            .matches()

            ) {

                continue;
            }

            safeTerms.add(
                    "'" + term + "'"
            );
        }

        return String.join(

                " | ",

                safeTerms
        );
    }

    /* ==========================================
       OVERVIEW QUESTION DETECTION
       ========================================== */

    private boolean isOverviewQuestion(String question) {

        if (question == null || question.isBlank()) {
            return false;
        }

        String normalized = Normalizer
                .normalize(question, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)
                .replaceAll("[\\p{P}\\p{S}\\s]+", " ")
                .strip();

        if (normalized.isBlank()) {
            return false;
        }

        // Direct overview commands.
        if (normalized.matches(
                "(summarize|summarise|summary|overview|synopsis|abstract|recap)"
        )) {
            return true;
        }

        // Preserve existing supported requests.
        if (Set.of(
                "give me a summary",
                "give me an overview",
                "what is this document about",
                "what is this pdf about",
                "pdf ka summary do",
                "is pdf ka summary do"
        ).contains(normalized)) {
            return true;
        }

        // Detect summarization intent.
        boolean summaryIntent = Pattern.compile(
                "\\b(summarize|summarise|summary|overview|synopsis|recap|gist|summarization|summarisation)\\b"
        ).matcher(normalized).find();

        // Detect references to the complete document.
        boolean documentReference = Pattern.compile(
                "\\b(pdf|document|file|book|report|paper|material|content|notes|text)\\b"
        ).matcher(normalized).find();

        // Topic-specific or page-specific requests should
        // continue through relevant chunk retrieval.
        boolean specificScope = Pattern.compile(
                "\\b(page|pages|chapter|chapters|section|sections|topic|topics|paragraph|paragraphs|unit|units)\\b"
        ).matcher(normalized).find();

        if (specificScope) {
            return false;
        }

        // Natural language document-summary requests.
        if (summaryIntent && documentReference) {

            String remaining = normalized
                    .replaceAll(
                            "\\b(summarize|summarise|summary|overview|synopsis|recap|gist|summarization|summarisation)\\b",
                            " "
                    )
                    .replaceAll(
                            "\\b(pdf|document|file|book|report|paper|material|content|notes|text)\\b",
                            " "
                    )
                    .replaceAll(
                            "\\b(a|an|the|this|that|my|me|you|your|please|can|could|would|give|provide|create|generate|make|write|prepare|of|for|in|to|with|and|it|is|entire|whole|complete|full|overall|brief|short|detailed|concise|comprehensive|quick|simple|easy|language|words|points|bullet|bullets|english|hindi|hinglish|ka|ki|ke|ko|do|de|dena|bana|banao|mujhe|iska|iski|pure|poore|puri|mein|mai|karo|kar|samjhao|batao|chahiye)\\b",
                            " "
                    )
                    .replaceAll("\\s+", " ")
                    .strip();

            if (remaining.isBlank()) {
                return true;
            }
        }

        // General summary requests without mentioning PDF.
        if (summaryIntent && !documentReference) {

            String remaining = normalized
                    .replaceAll(
                            "\\b(summarize|summarise|summary|overview|synopsis|recap|gist)\\b",
                            " "
                    )
                    .replaceAll(
                            "\\b(a|an|the|this|that|it|me|my|you|please|can|could|would|give|provide|generate|make|write|of|for|in|to|brief|short|detailed|complete|quick|simple|concise|overall|english|hindi|hinglish|mujhe|iska|iski|do|de|dena|banao|bana|karo|kar|chahiye|mein|mai)\\b",
                            " "
                    )
                    .replaceAll("\\s+", " ")
                    .strip();

            if (remaining.isBlank()) {
                return true;
            }
        }

        // Document-wide explanation requests.
        if (normalized.matches(
                "(please )?(explain|describe|introduce) (me )?(this |the |my |entire |whole )*(pdf|document|file|book|report|paper)( in (simple words|detail|hindi|english|hinglish))?"
        )) {
            return true;
        }

        // Document purpose and main-idea questions.
        if (normalized.matches(
                "what (is|are) (the )?(main idea|main ideas|main points|key points|purpose|central idea|main theme|key takeaways) (of|in|from) (this |the |my )?(pdf|document|file|book|report|paper)"
        )) {
            return true;
        }

        if (normalized.matches(
                "what (is|s) (this |the |my )?(pdf|document|file|book|report|paper) about"
        )) {
            return true;
        }

        // Hinglish document-wide explanation.
        if (normalized.matches(
                "(mujhe )?(is |iss |ye |yeh |pure |poore |puri )*(pdf|document|file|book) (ko |ke bare mein |ke baare mein )?(samjhao|samjha do|batao|bata do)"
        )) {
            return true;
        }

        // Hindi document-wide summary.
        if (normalized.matches(
                "(मुझे )?(इस |पूरी |पूरे )*(पीडीएफ|दस्तावेज़|दस्तावेज|किताब|pdf|document) (का |की |को )?(सारांश|सार|समझाओ|समझा दो|सारांश बताओ|सारांश दो|सारांश लिखो)"
        )) {
            return true;
        }

        return false;
    }

    /* ==========================================
       SELECT RELEVANT CHUNKS
       ========================================== */

    private List<RetrievedChunk> selectChunks(

            List<RetrievedChunk> candidates

    ) throws IOException {

        List<RetrievedChunk> selected =
                new ArrayList<>();

        Set<String> selectedIds =
                new HashSet<>();

        for (RetrievedChunk candidate : candidates) {

            checkInterrupted();

            if (

                    candidate == null

                            || candidate.text() == null

                            || candidate.text().isBlank()

            ) {

                continue;
            }

            if (selectedIds.contains(candidate.chunkId())) {

                continue;
            }

            long pageChunkCount =
                    selected.stream()

                            .filter(
                                    chunk ->
                                            chunk.pageNumber()
                                                    == candidate.pageNumber()
                            )

                            .count();

            if (pageChunkCount >= MAX_CHUNKS_PER_PAGE) {

                continue;
            }

            if (isNearDuplicate(candidate, selected)) {

                continue;
            }

            selected.add(candidate);

            selectedIds.add(
                    candidate.chunkId()
            );

            if (selected.size() >= MAX_SELECTED_CHUNKS) {

                break;
            }
        }

        return selected;
    }

    /* ==========================================
       DUPLICATE CONTENT DETECTION
       ========================================== */

    private boolean isNearDuplicate(

            RetrievedChunk candidate,

            List<RetrievedChunk> selected

    ) {

        Set<String> candidateWords =
                tokenizeContent(
                        candidate.text()
                );

        for (RetrievedChunk existing : selected) {

            if (existing.text().equals(candidate.text())) {

                return true;
            }

            /*
             * Avoid removing short passages merely
             * because they share common words.
             */

            if (candidateWords.size() < 8) {

                continue;
            }

            Set<String> existingWords =
                    tokenizeContent(
                            existing.text()
                    );

            if (existingWords.size() < 8) {

                continue;
            }

            double similarity =
                    jaccardSimilarity(

                            candidateWords,

                            existingWords
                    );

            if (

                    similarity
                            >= MAX_DUPLICATE_SIMILARITY

            ) {

                return true;
            }
        }

        return false;
    }

    /* ==========================================
       CONTENT TOKENIZATION
       ========================================== */

    private Set<String> tokenizeContent(

            String content

    ) {

        Set<String> words =
                new HashSet<>();

        Matcher matcher =
                TOKEN_PATTERN.matcher(

                        content.toLowerCase(
                                Locale.ROOT
                        )
                );

        while (matcher.find()) {

            String word =
                    matcher.group();

            if (!STOP_WORDS.contains(word)) {

                words.add(word);
            }
        }

        return words;
    }

    /* ==========================================
       JACCARD SIMILARITY
       ========================================== */

    private double jaccardSimilarity(

            Set<String> first,

            Set<String> second

    ) {

        if (first.isEmpty() || second.isEmpty()) {

            return 0.0;
        }

        int intersection = 0;

        for (String word : first) {

            if (second.contains(word)) {

                intersection++;
            }
        }

        int union =

                first.size()

                        + second.size()

                        - intersection;

        return union == 0

                ? 0.0

                : intersection / (double) union;
    }

    /* ==========================================
       CONTEXT BUILD RESULT
       ========================================== */

    private record ContextBuildResult(

            String context,

            List<RetrievedChunk> includedChunks

    ) {}

    /* ==========================================
       BUILD BOUNDED AI CONTEXT
       ========================================== */

    private ContextBuildResult buildContext(

            List<RetrievedChunk> selectedChunks,

            RetrievalStrategy strategy,

            int totalDocumentPages

    ) {

        if (selectedChunks.isEmpty()) {

            return new ContextBuildResult(

                    "",

                    List.of()
            );
        }

        String header =

                "BEGIN RETRIEVED PDF EXCERPTS\n"

                        + "Total document pages: "

                        + totalDocumentPages

                        + "\n"

                        + "Retrieval strategy: "

                        + strategy.name()

                        + "\n"

                        + "These excerpts are partial "
                        + "document evidence, not the "
                        + "complete document.\n\n";

        String footer =
                "\nEND RETRIEVED PDF EXCERPTS";

        int remainingBudget =

                MAX_CONTEXT_CHARACTERS

                        - header.length()

                        - footer.length();

        List<RetrievedChunk> included =
                new ArrayList<>();

        /*
         * Allocate context budget in relevance
         * order before restoring document order.
         */

        for (RetrievedChunk chunk : selectedChunks) {

            String section =
                    formatChunk(chunk);

            if (section.length() > remainingBudget) {

                continue;
            }

            included.add(chunk);

            remainingBudget -=
                    section.length();
        }

        if (included.isEmpty()) {

            return new ContextBuildResult(

                    "",

                    List.of()
            );
        }

        /*
         * Restore original document order for
         * coherent reading and page references.
         */

        included.sort(

                Comparator

                        .comparingInt(
                                RetrievedChunk::pageNumber
                        )

                        .thenComparingLong(
                                RetrievedChunk::chunkIndex
                        )
        );

        StringBuilder context =
                new StringBuilder(
                        MAX_CONTEXT_CHARACTERS
                );

        context.append(header);

        for (RetrievedChunk chunk : included) {

            context.append(
                    formatChunk(chunk)
            );
        }

        context.append(footer);

        return new ContextBuildResult(

                context.toString(),

                List.copyOf(included)
        );
    }

    /* ==========================================
       FORMAT SOURCE CHUNK
       ========================================== */

    private String formatChunk(

            RetrievedChunk chunk

    ) {

        return

                "[PDF Page "

                        + chunk.pageNumber()

                        + " | Chunk "

                        + chunk.chunkIndex()

                        + "]\n"

                        + chunk.text()

                        + "\n\n";
    }

    /* ==========================================
       BUILD SOURCE REFERENCES
       ========================================== */

    private List<SourceReference> buildSourceReferences(

            List<RetrievedChunk> chunks

    ) {

        java.util.Map<Integer, Integer> pageCounts =
                new java.util.TreeMap<>();

        for (RetrievedChunk chunk : chunks) {

            pageCounts.merge(

                    chunk.pageNumber(),

                    1,

                    Integer::sum
            );
        }

        List<SourceReference> sources =
                new ArrayList<>();

        pageCounts.forEach(

                (pageNumber, count) ->

                        sources.add(

                                new SourceReference(

                                        pageNumber,

                                        count
                                )
                        )
        );

        return sources;
    }

    /* ==========================================
       AUTHENTICATED OWNER ISOLATION
       ========================================== */

    private String currentOwnerKey() {

        Authentication authentication =
                SecurityContextHolder

                        .getContext()

                        .getAuthentication();

        if (

                authentication == null

                        || !authentication.isAuthenticated()

                        || authentication
                        instanceof AnonymousAuthenticationToken

        ) {

            throw new ResponseStatusException(

                    HttpStatus.UNAUTHORIZED,

                    "Authentication is required."
            );
        }

        String owner =
                authentication.getName();

        if (owner == null || owner.isBlank()) {

            throw new ResponseStatusException(

                    HttpStatus.UNAUTHORIZED,

                    "Invalid authenticated user."
            );
        }

        try {

            MessageDigest digest =
                    MessageDigest.getInstance(
                            "SHA-256"
                    );

            return HexFormat.of().formatHex(

                    digest.digest(

                            owner.getBytes(
                                    StandardCharsets.UTF_8
                            )
                    )
            );

        } catch (NoSuchAlgorithmException exception) {

            throw new IllegalStateException(

                    "SHA-256 is unavailable.",

                    exception
            );
        }
    }

    /* ==========================================
       INTERRUPTION CHECK
       ========================================== */

    private void checkInterrupted()
            throws IOException {

        if (

                Thread.currentThread()
                        .isInterrupted()

        ) {

            throw new IOException(

                    "Document retrieval cancelled."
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