package documind.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.security.authentication
        .UsernamePasswordAuthenticationToken;

import org.springframework.security.core.authority
        .SimpleGrantedAuthority;

import org.springframework.security.core.context
        .SecurityContextHolder;

import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;


import java.security.MessageDigest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK
)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("DocuMind RAG Context Retrieval Integration Tests")
class DocumentRetrievalServiceTest {

    // ==========================================
    // CONFIGURATION
    // ==========================================

    private static final int EXPECTED_PAGES = 4;

    private static final long EXPECTED_CHUNKS = 4L;

    private static final int MAX_CONTEXT_CHARACTERS = 24000;

    private static final int MAX_SELECTED_CHUNKS = 12;

    private static final int MAX_CANDIDATE_CHUNKS = 40;

    private static final int MAX_CHUNKS_PER_PAGE = 4;

    private static final Path METADATA_PATH = Path.of(
            "tests",
            "phase26",
            "rag_test_metadata.json"
    );

    private static final Path PDF_PATH = Path.of(
            "tests",
            "phase26",
            "rag_test_document.pdf"
    );

    private static final String GREEN = "\033[92m";

    private static final String CYAN = "\033[96m";

    private static final String RESET = "\033[0m";


    // ==========================================
    // DEPENDENCIES
    // ==========================================

    @Autowired
    private DocumentRetrievalService retrievalService;

    @Autowired
    private DocumentIndexService indexService;

    @Autowired
    private JdbcTemplate jdbcTemplate;


    // ==========================================
    // TEST FIXTURE
    // ==========================================

    private String documentId;

    private String ownerEmail;

    private final List<Long> retrievalTimes =
            new ArrayList<>();


    // ==========================================
    // INITIALIZE TEST FIXTURE
    // ==========================================

    @BeforeAll
    void initializeFixture() throws Exception {

        heading("INITIALIZE RAG RETRIEVAL FIXTURE");

        assertTrue(
                Files.isRegularFile(METADATA_PATH),
                "Test 03 metadata file must exist"
        );

        assertTrue(
                Files.isRegularFile(PDF_PATH),
                "Original test PDF must exist"
        );

        ObjectMapper mapper = new ObjectMapper();

        JsonNode metadata = mapper.readTree(
                Files.readString(METADATA_PATH)
        );

        documentId = metadata.path(
                "documentId"
        ).asText();

        ownerEmail = metadata.path(
                "email"
        ).asText();

        assertTrue(
                documentId.matches("[a-f0-9]{64}"),
                "Document ID must be a SHA-256 hash"
        );

        assertFalse(
                ownerEmail.isBlank(),
                "Document owner email is required"
        );

        assertEquals(
                EXPECTED_PAGES,
                metadata.path("expectedPages").asInt()
        );

        byte[] pdfBytes = Files.readAllBytes(PDF_PATH);

        assertEquals(
                metadata.path("fileSizeBytes").asLong(),
                pdfBytes.length
        );

        String actualHash = HexFormat.of().formatHex(
                MessageDigest
                        .getInstance("SHA-256")
                        .digest(pdfBytes)
        );

        assertEquals(
                documentId,
                actualHash,
                "Original PDF integrity mismatch"
        );

        String databaseName = jdbcTemplate.queryForObject(
                "SELECT current_database()",
                String.class
        );

        assertEquals(
                "documind_db",
                databaseName,
                "Test must use the DocuMind database"
        );

        authenticateOwner();

        try {

            assertTrue(
                    indexService.isReady(documentId),
                    "Document must already be indexed"
            );

            var index = indexService.getReadyIndex(
                    documentId
            );

            assertEquals(
                    EXPECTED_PAGES,
                    index.totalPages()
            );

            assertEquals(
                    EXPECTED_CHUNKS,
                    index.totalChunks()
            );

            System.out.println(
                    "Document ID: " + documentId
            );

            System.out.println(
                    "Database: " + databaseName
            );

            System.out.println(
                    "Total pages: " + index.totalPages()
            );

            System.out.println(
                    "Total chunks: " + index.totalChunks()
            );

            pass("Existing document index is READY");

        } finally {

            SecurityContextHolder.clearContext();

        }
    }


    // ==========================================
    // SECURITY CONTEXT
    // ==========================================

    @BeforeEach
    void setupAuthentication() {

        authenticateOwner();

    }

    @AfterEach
    void clearAuthentication() {

        SecurityContextHolder.clearContext();

    }

    private void authenticateOwner() {

        var authentication =
                new UsernamePasswordAuthenticationToken(
                        ownerEmail,
                        null,
                        List.of(
                                new SimpleGrantedAuthority(
                                        "ROLE_USER"
                                )
                        )
                );

        var context =
                SecurityContextHolder.createEmptyContext();

        context.setAuthentication(authentication);

        SecurityContextHolder.setContext(context);

    }


    // ==========================================
    // TEST 01: BINARY SEARCH
    // ==========================================

    @Test
    @Order(1)
    @DisplayName("01 - Binary search retrieval")
    void shouldRetrieveBinarySearch() throws Exception {

        var result = retrieve(
                "What is the time complexity of binary search?"
        );

        verifyRelevantResult(result);

        assertContainsPage(result, 1);

        assertPageContains(
                result,
                1,
                "binary search"
        );

        assertPageContains(
                result,
                1,
                "O(log n)"
        );

        pass("Binary search facts retrieved from page 1");

    }


    // ==========================================
    // TEST 02: BACKTRACKING
    // ==========================================

    @Test
    @Order(2)
    @DisplayName("02 - Backtracking retrieval")
    void shouldRetrieveBacktracking() throws Exception {

        var result = retrieve(
                "How many subsets can backtracking generate?"
        );

        verifyRelevantResult(result);

        assertContainsPage(result, 2);

        assertPageContains(
                result,
                2,
                "backtracking"
        );

        assertPageContains(
                result,
                2,
                "2^n"
        );

        pass("Backtracking facts retrieved from page 2");

    }


    // ==========================================
    // TEST 03: POSTGRESQL
    // ==========================================

    @Test
    @Order(3)
    @DisplayName("03 - PostgreSQL retrieval")
    void shouldRetrievePostgreSql() throws Exception {

        var result = retrieve(
                "What are GIN indexes in PostgreSQL?"
        );

        verifyRelevantResult(result);

        assertContainsPage(result, 3);

        assertPageContains(
                result,
                3,
                "PostgreSQL"
        );

        assertPageContains(
                result,
                3,
                "GIN"
        );

        pass("PostgreSQL facts retrieved from page 3");

    }


    // ==========================================
    // TEST 04: CONTROLLED LAUNCH YEAR
    // ==========================================

    @Test
    @Order(4)
    @DisplayName("04 - ORION742 launch year")
    void shouldRetrieveLaunchYear() throws Exception {

        var result = retrieve(
                "What is the launch year of ORION742?"
        );

        verifyRelevantResult(result);

        assertContainsPage(result, 4);

        assertPageContains(
                result,
                4,
                "ORION742"
        );

        assertPageContains(
                result,
                4,
                "2042"
        );

        pass("Controlled launch year retrieved");

    }


    // ==========================================
    // TEST 05: CONTROLLED DIRECTOR
    // ==========================================

    @Test
    @Order(5)
    @DisplayName("05 - ORION742 director")
    void shouldRetrieveDirector() throws Exception {

        var result = retrieve(
                "Who is the director of ORION742?"
        );

        verifyRelevantResult(result);

        assertContainsPage(result, 4);

        assertPageContains(
                result,
                4,
                "Alex Morgan"
        );

        pass("Controlled director retrieved");

    }


    // ==========================================
    // TEST 06: CONTROLLED TEAM SIZE
    // ==========================================

    @Test
    @Order(6)
    @DisplayName("06 - ORION742 team size")
    void shouldRetrieveTeamSize() throws Exception {

        var result = retrieve(
                "What is the team size of ORION742?"
        );

        verifyRelevantResult(result);

        assertContainsPage(result, 4);

        assertPageContains(
                result,
                4,
                "17"
        );

        pass("Controlled team size retrieved");

    }


    // ==========================================
    // TEST 07: DOCUMENT OVERVIEW
    // ==========================================

    @Test
    @Order(7)
    @DisplayName("07 - Complete document overview")
    void shouldRetrieveDocumentOverview()
            throws Exception {

        var result = retrieve(
                "Summarize this document"
        );

        assertEquals(
                DocumentRetrievalService
                        .RetrievalStrategy
                        .DOCUMENT_OVERVIEW,
                result.strategy()
        );

        assertTrue(
                result.relevantContextFound()
        );

        assertEquals(
                EXPECTED_PAGES,
                result.totalDocumentPages()
        );

        assertEquals(
                EXPECTED_CHUNKS,
                result.totalDocumentChunks()
        );

        assertEquals(
                4,
                result.selectedChunkCount()
        );

        assertEquals(
                Set.of(1, 2, 3, 4),
                sourcePages(result)
        );

        assertTrue(
                result.contextCharacters()
                        <= MAX_CONTEXT_CHARACTERS
        );

        pass("Document overview covers all four pages");

    }


    // ==========================================
    // TEST 08: NO RELEVANT CONTEXT
    // ==========================================

    @Test
    @Order(8)
    @DisplayName("08 - Unknown keyword retrieval")
    void shouldReturnNoRelevantContext()
            throws Exception {

        var result = retrieve(
                "zzqnonexistentterm987654321"
        );

        assertEquals(
                DocumentRetrievalService
                        .RetrievalStrategy
                        .NO_RELEVANT_CONTEXT,
                result.strategy()
        );

        assertFalse(
                result.relevantContextFound()
        );

        assertEquals(
                0,
                result.selectedChunkCount()
        );

        assertEquals(
                0,
                result.candidateCount()
        );

        assertTrue(
                result.chunks().isEmpty()
        );

        assertTrue(
                result.sources().isEmpty()
        );

        assertTrue(
                result.context().isBlank()
        );

        assertEquals(
                0,
                result.contextCharacters()
        );

        pass("Unknown keyword returns no context");

    }


    // ==========================================
    // TEST 09: CONTEXT INTEGRITY
    // ==========================================

    @Test
    @Order(9)
    @DisplayName("09 - Context integrity")
    void shouldPreserveContextIntegrity()
            throws Exception {

        var result = retrieve(
                "Summarize this document"
        );

        String context = result.context();

        assertNotNull(context);

        assertFalse(context.isBlank());

        assertEquals(
                context.length(),
                result.contextCharacters()
        );

        assertTrue(
                context.contains(
                        "BEGIN RETRIEVED PDF EXCERPTS"
                )
        );

        assertTrue(
                context.contains(
                        "END RETRIEVED PDF EXCERPTS"
                )
        );

        assertEquals(
                result.chunks().size(),
                result.selectedChunkCount()
        );

        Set<String> uniqueChunkIds =
                new HashSet<>();

        Map<Integer, Long> expectedSources =
                new TreeMap<>();

        long previousChunkIndex = -1;

        for (var chunk : result.chunks()) {

            assertTrue(
                    uniqueChunkIds.add(
                            chunk.chunkId()
                    ),
                    "Duplicate chunk selected"
            );

            assertTrue(
                    chunk.chunkId()
                            .matches("[a-f0-9]{64}")
            );

            assertTrue(
                    chunk.pageNumber() >= 1
                            && chunk.pageNumber()
                            <= EXPECTED_PAGES
            );

            assertTrue(
                    chunk.chunkIndex()
                            > previousChunkIndex,
                    "Chunks must preserve document order"
            );

            previousChunkIndex =
                    chunk.chunkIndex();

            assertNotNull(chunk.text());

            assertFalse(chunk.text().isBlank());

            assertEquals(
                    chunk.text().length(),
                    chunk.characterCount()
            );

            assertEquals(
                    chunk.endOffset()
                            - chunk.startOffset(),
                    chunk.characterCount()
            );

            assertTrue(
                    context.contains(chunk.text()),
                    "Selected chunk missing from context"
            );

            assertTrue(
                    context.contains(
                            "[PDF Page "
                                    + chunk.pageNumber()
                                    + " | Chunk "
                    ),
                    "Original page reference missing"
            );

            expectedSources.merge(
                    chunk.pageNumber(),
                    1L,
                    Long::sum
            );

        }

        Map<Integer, Long> actualSources =
                new TreeMap<>();

        for (var source : result.sources()) {

            assertNull(
                    actualSources.put(
                            source.pageNumber(),
                            (long) source.selectedChunks()
                    ),
                    "Duplicate source page"
            );

        }

        assertEquals(
                expectedSources,
                actualSources
        );

        pass("Context and source references are consistent");

    }


    // ==========================================
    // TEST 10: RETRIEVAL LIMITS
    // ==========================================

    @Test
    @Order(10)
    @DisplayName("10 - Retrieval safety limits")
    void shouldRespectRetrievalLimits()
            throws Exception {

        var result = retrieve(
                "Binary search backtracking PostgreSQL "
                        + "ORION742 subsets GIN indexes "
                        + "launch year director team size"
        );

        verifyRelevantResult(result);

        assertTrue(
                result.candidateCount()
                        <= MAX_CANDIDATE_CHUNKS
        );

        assertTrue(
                result.selectedChunkCount()
                        <= MAX_SELECTED_CHUNKS
        );

        assertTrue(
                result.contextCharacters()
                        <= MAX_CONTEXT_CHARACTERS
        );

        assertTrue(
                result.selectedChunkCount()
                        <= result.candidateCount()
        );

        Map<Integer, Long> chunksPerPage =
                result.chunks()
                        .stream()
                        .collect(
                                Collectors.groupingBy(
                                        DocumentRetrievalService
                                                .RetrievedChunk
                                                ::pageNumber,
                                        Collectors.counting()
                                )
                        );

        for (long count : chunksPerPage.values()) {

            assertTrue(
                    count <= MAX_CHUNKS_PER_PAGE
            );

        }

        pass("Observed retrieval remains within limits");

    }


    // ==========================================
    // TEST 11: REPEATED RETRIEVAL
    // ==========================================

    @Test
    @Order(11)
    @DisplayName("11 - Deterministic repeated retrieval")
    void shouldReturnConsistentResults()
            throws Exception {

        String question =
                "What is the launch year of ORION742?";

        var baseline = retrieve(question);

        verifyRelevantResult(baseline);

        for (int attempt = 1; attempt <= 5; attempt++) {

            var result = retrieve(question);

            assertEquals(
                    baseline.strategy(),
                    result.strategy()
            );

            assertEquals(
                    baseline.context(),
                    result.context()
            );

            assertEquals(
                    baseline.sources(),
                    result.sources()
            );

            assertEquals(
                    baseline.chunks(),
                    result.chunks()
            );

            assertEquals(
                    baseline.selectedChunkCount(),
                    result.selectedChunkCount()
            );

            assertEquals(
                    baseline.contextCharacters(),
                    result.contextCharacters()
            );

            pass(
                    "Repeated retrieval "
                            + attempt
                            + "/5 consistent"
            );

        }

    }


    // ==========================================
    // TEST 12: EMPTY QUESTION
    // ==========================================

    @Test
    @Order(12)
    @DisplayName("12 - Empty question rejected")
    void shouldRejectEmptyQuestion() {

        assertRejected(
                documentId,
                "",
                400
        );

        assertRejected(
                documentId,
                "   ",
                400
        );

        assertRejected(
                documentId,
                null,
                400
        );

        pass("Empty questions rejected");

    }


    // ==========================================
    // TEST 13: OVERSIZED QUESTION
    // ==========================================

    @Test
    @Order(13)
    @DisplayName("13 - Oversized question rejected")
    void shouldRejectOversizedQuestion() {

        assertRejected(
                documentId,
                "a".repeat(4001),
                400
        );

        pass("Oversized question rejected");

    }


    // ==========================================
    // TEST 14: INVALID DOCUMENT ID
    // ==========================================

    @Test
    @Order(14)
    @DisplayName("14 - Invalid document ID rejected")
    void shouldRejectInvalidDocumentId() {

        assertRejected(
                "invalid-document-id",
                "Explain binary search",
                400
        );

        pass("Invalid document ID rejected");

    }


    // ==========================================
    // TEST 15: UNAUTHENTICATED ACCESS
    // ==========================================

    @Test
    @Order(15)
    @DisplayName("15 - Unauthenticated retrieval rejected")
    void shouldRejectUnauthenticatedRetrieval() {

        SecurityContextHolder.clearContext();

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> retrievalService.retrieve(
                                documentId,
                                "Explain binary search"
                        )
                );

        int status =
                exception.getStatusCode().value();

        assertTrue(
                status == 401 || status == 403,
                "Expected authentication rejection"
        );

        pass("Unauthenticated retrieval rejected");

    }


    // ==========================================
    // COMMON RETRIEVAL VALIDATION
    // ==========================================

    private void verifyRelevantResult(
            DocumentRetrievalService.RetrievalResult result
    ) {

        assertNotNull(result);

        assertEquals(
                documentId,
                result.documentId()
        );

        assertEquals(
                DocumentRetrievalService
                        .RetrievalStrategy
                        .FULL_TEXT_SEARCH,
                result.strategy()
        );

        assertTrue(
                result.relevantContextFound()
        );

        assertEquals(
                EXPECTED_PAGES,
                result.totalDocumentPages()
        );

        assertEquals(
                EXPECTED_CHUNKS,
                result.totalDocumentChunks()
        );

        assertTrue(
                result.candidateCount() > 0
        );

        assertTrue(
                result.selectedChunkCount() > 0
        );

        assertTrue(
                result.selectedChunkCount()
                        <= result.candidateCount()
        );

        assertTrue(
                result.selectedChunkCount()
                        <= MAX_SELECTED_CHUNKS
        );

        assertTrue(
                result.candidateCount()
                        <= MAX_CANDIDATE_CHUNKS
        );

        assertNotNull(result.context());

        assertFalse(
                result.context().isBlank()
        );

        assertEquals(
                result.context().length(),
                result.contextCharacters()
        );

        assertTrue(
                result.contextCharacters()
                        <= MAX_CONTEXT_CHARACTERS
        );

        assertEquals(
                result.chunks().size(),
                result.selectedChunkCount()
        );

        assertFalse(
                result.sources().isEmpty()
        );

        assertTrue(
                result.retrievalTimeMs() >= 0
        );

        for (var chunk : result.chunks()) {

            assertTrue(
                    Double.isFinite(
                            chunk.relevanceScore()
                    )
            );

            assertTrue(
                    chunk.relevanceScore() > 0
            );

        }

    }


    // ==========================================
    // RETRIEVAL EXECUTION
    // ==========================================

    private DocumentRetrievalService.RetrievalResult retrieve(
            String question
    ) throws Exception {

        heading("RETRIEVAL QUERY");

        System.out.println(
                "Question: " + question
        );

        var result = retrievalService.retrieve(
                documentId,
                question
        );

        retrievalTimes.add(
                result.retrievalTimeMs()
        );

        System.out.println(
                "Strategy: " + result.strategy()
        );

        System.out.println(
                "Search terms: " + result.searchTerms()
        );

        System.out.println(
                "Candidates: " + result.candidateCount()
        );

        System.out.println(
                "Selected chunks: "
                        + result.selectedChunkCount()
        );

        System.out.println(
                "Source pages: " + sourcePages(result)
        );

        System.out.println(
                "Context characters: "
                        + result.contextCharacters()
        );

        System.out.println(
                "Retrieval time: "
                        + result.retrievalTimeMs()
                        + " ms"
        );

        for (var chunk : result.chunks()) {

            System.out.printf(
                    Locale.ROOT,
                    "Page %d | Chunk %d | Score %.6f%n",
                    chunk.pageNumber(),
                    chunk.chunkIndex(),
                    chunk.relevanceScore()
            );

        }

        return result;

    }


    // ==========================================
    // ASSERTION UTILITIES
    // ==========================================

    private Set<Integer> sourcePages(
            DocumentRetrievalService.RetrievalResult result
    ) {

        return result.sources()
                .stream()
                .map(
                        DocumentRetrievalService
                                .SourceReference
                                ::pageNumber
                )
                .collect(Collectors.toSet());

    }

    private void assertContainsPage(
            DocumentRetrievalService.RetrievalResult result,
            int expectedPage
    ) {

        assertTrue(
                sourcePages(result).contains(expectedPage),
                "Expected source page: " + expectedPage
        );

    }

    private void assertPageContains(
            DocumentRetrievalService.RetrievalResult result,
            int pageNumber,
            String expectedText
    ) {

        String pageText = result.chunks()
                .stream()
                .filter(
                        chunk ->
                                chunk.pageNumber()
                                        == pageNumber
                )
                .map(
                        DocumentRetrievalService
                                .RetrievedChunk
                                ::text
                )
                .collect(
                        Collectors.joining("\n")
                )
                .toLowerCase(Locale.ROOT);

        assertTrue(
                pageText.contains(
                        expectedText.toLowerCase(
                                Locale.ROOT
                        )
                ),
                "Expected text on page "
                        + pageNumber
                        + ": "
                        + expectedText
        );

    }

    private void assertRejected(
            String id,
            String question,
            int expectedStatus
    ) {

        ResponseStatusException exception =
                assertThrows(
                        ResponseStatusException.class,
                        () -> retrievalService.retrieve(
                                id,
                                question
                        )
                );

        assertEquals(
                expectedStatus,
                exception.getStatusCode().value()
        );

    }


    // ==========================================
    // PERFORMANCE REPORT
    // ==========================================

    @org.junit.jupiter.api.AfterAll
    void printPerformanceReport() {

        heading("RETRIEVAL PERFORMANCE REPORT");

        if (retrievalTimes.isEmpty()) {

            System.out.println(
                    "No successful retrieval measurements."
            );

            return;

        }

        double average = retrievalTimes
                .stream()
                .mapToLong(Long::longValue)
                .average()
                .orElse(0.0);

        long minimum = retrievalTimes
                .stream()
                .mapToLong(Long::longValue)
                .min()
                .orElse(0L);

        long maximum = retrievalTimes
                .stream()
                .mapToLong(Long::longValue)
                .max()
                .orElse(0L);

        System.out.println(
                "Measured retrievals : "
                        + retrievalTimes.size()
        );

        System.out.printf(
                Locale.ROOT,
                "Average retrieval   : %.2f ms%n",
                average
        );

        System.out.println(
                "Minimum retrieval   : "
                        + minimum + " ms"
        );

        System.out.println(
                "Maximum retrieval   : "
                        + maximum + " ms"
        );

        System.out.println(
                "Gemini API calls    : "
                        + "Not invoked by test methods"
        );

        System.out.println(
                "Check Maven Surefire results "
                        + "for final test status."
        );

    }


    // ==========================================
    // OUTPUT UTILITIES
    // ==========================================

    private static void heading(String title) {

        System.out.println(
                "\n"
                        + CYAN
                        + "=".repeat(70)
        );

        System.out.println(title);

        System.out.println(
                "=".repeat(70)
                        + RESET
        );

    }

    private static void pass(String message) {

        System.out.println(
                GREEN
                        + "[PASS] "
                        + RESET
                        + message
        );

    }

}