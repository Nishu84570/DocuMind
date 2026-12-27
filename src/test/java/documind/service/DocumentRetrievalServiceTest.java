package documind.service;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;

import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import org.junit.jupiter.api.*;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import java.security.MessageDigest;

import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK
)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DocumentRetrievalServiceTest {

    private static final Path ROOT = temporaryDirectory();

    private final String owner =
            "rag-ci-" + UUID.randomUUID() + "@example.test";

    @Autowired
    private DocumentStorageService storage;

    @Autowired
    private DocumentIndexService index;

    @Autowired
    private DocumentRetrievalService retrieval;

    @Autowired
    private JdbcTemplate jdbc;

    private String documentId;

    private static Path temporaryDirectory() {

        try {

            return Files.createTempDirectory(
                    "documind-rag-test-"
            );

        } catch (Exception ex) {

            throw new IllegalStateException(ex);
        }
    }

    @DynamicPropertySource
    static void storageProperties(
            DynamicPropertyRegistry registry
    ) {

        registry.add(
                "documind.storage.root",
                () -> ROOT.resolve("documents").toString()
        );

        registry.add(
                "documind.upload.root",
                () -> ROOT.resolve("uploads").toString()
        );
    }

    private void loginAs(String email) {

        var context =
                SecurityContextHolder.createEmptyContext();

        context.setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        email,
                        null,
                        List.of(
                                new SimpleGrantedAuthority(
                                        "ROLE_USER"
                                )
                        )
                )
        );

        SecurityContextHolder.setContext(context);
    }

    @BeforeAll
    void createFixture() throws Exception {

        loginAs(owner);

        try {

            byte[] pdf = createPdf();

            documentId = storage.store(
                    new MockMultipartFile(
                            "file",
                            "rag-test.pdf",
                            "application/pdf",
                            pdf
                    )
            ).documentId();

            String expectedHash = HexFormat.of()
                    .formatHex(
                            MessageDigest
                                    .getInstance("SHA-256")
                                    .digest(pdf)
                    );

            assertEquals(
                    expectedHash,
                    documentId
            );

            var prepared = index.prepare(
                    documentId,
                    event -> {}
            );

            assertFalse(prepared.cacheHit());

            assertEquals(
                    DocumentIndexService.IndexStatus.READY,
                    prepared.index().status()
            );

            assertEquals(
                    4,
                    prepared.index().totalPages()
            );

            assertEquals(
                    4L,
                    prepared.index().totalChunks()
            );

        } finally {

            SecurityContextHolder.clearContext();
        }
    }

    @BeforeEach
    void authenticate() {

        loginAs(owner);
    }

    @AfterEach
    void clearAuthentication() {

        SecurityContextHolder.clearContext();
    }

    @AfterAll
    void cleanup() throws Exception {

        String ownerKey = HexFormat.of()
                .formatHex(
                        MessageDigest
                                .getInstance("SHA-256")
                                .digest(
                                        owner.getBytes(
                                                StandardCharsets.UTF_8
                                        )
                                )
                );

        if (documentId != null) {

            jdbc.update(
                    """
                    DELETE FROM document_indexes
                    WHERE owner_key = ?
                      AND document_id = ?
                    """,
                    ownerKey,
                    documentId
            );
        }

        try (var paths = Files.walk(ROOT)) {

            for (Path path :
                    paths.sorted(
                            Comparator.reverseOrder()
                    ).toList()) {

                Files.deleteIfExists(path);
            }
        }
    }

    private byte[] createPdf() throws Exception {

        List<String> pages = List.of(

                "Binary search works on sorted arrays. "
                        + "Its time complexity is O(log n).",

                "Backtracking generates 2^n subsets "
                        + "using recursive choices.",

                "PostgreSQL GIN indexes support full text "
                        + "search and efficient token lookup.",

                "ORION742 is a fictional mission. "
                        + "Its launch year is 2042."
        );

        try (
                PDDocument pdf = new PDDocument();

                ByteArrayOutputStream output =
                        new ByteArrayOutputStream()
        ) {

            for (String text : pages) {

                PDPage page = new PDPage();

                pdf.addPage(page);

                try (
                        PDPageContentStream stream =
                                new PDPageContentStream(
                                        pdf,
                                        page
                                )
                ) {

                    stream.beginText();

                    stream.setFont(
                            new PDType1Font(
                                    Standard14Fonts
                                            .FontName
                                            .HELVETICA
                            ),
                            11
                    );

                    stream.newLineAtOffset(40, 700);

                    stream.showText(text);

                    stream.endText();
                }
            }

            pdf.save(output);

            return output.toByteArray();
        }
    }

    private DocumentRetrievalService.RetrievalResult ask(
            String question
    ) throws Exception {

        return retrieval.retrieve(
                documentId,
                question
        );
    }

    private void assertPage(
            String question,
            int page,
            String text
    ) throws Exception {

        var result = ask(question);

        assertTrue(
                result.relevantContextFound()
        );

        assertTrue(
                result.chunks()
                        .stream()
                        .anyMatch(chunk ->

                                chunk.pageNumber() == page

                                && chunk.text()
                                .toLowerCase(Locale.ROOT)
                                .contains(
                                        text.toLowerCase(
                                                Locale.ROOT
                                        )
                                )
                        )
        );

        assertTrue(
                result.sources()
                        .stream()
                        .anyMatch(source ->
                                source.pageNumber() == page
                        )
        );
    }

    // ==========================================
    // TEST 01 — BINARY SEARCH
    // ==========================================

    @Test
    void binarySearch() throws Exception {

        assertPage(
                "binary search",
                1,
                "O(log n)"
        );
    }

    // ==========================================
    // TEST 02 — BACKTRACKING
    // ==========================================

    @Test
    void backtracking() throws Exception {

        assertPage(
                "backtracking",
                2,
                "2^n"
        );
    }

    // ==========================================
    // TEST 03 — DATABASE SEARCH
    // ==========================================

    @Test
    void postgresSearch() throws Exception {

        assertPage(
                "PostgreSQL GIN",
                3,
                "GIN"
        );
    }

    // ==========================================
    // TEST 04 — FACTUAL RETRIEVAL
    // ==========================================

    @Test
    void missionLaunch() throws Exception {

        assertPage(
                "ORION742",
                4,
                "2042"
        );
    }

    // ==========================================
    // TEST 05 — DOCUMENT OVERVIEW
    // ==========================================

    @Test
    void overview() throws Exception {

        var result = ask("summarize");

        assertEquals(
                DocumentRetrievalService
                        .RetrievalStrategy
                        .DOCUMENT_OVERVIEW,
                result.strategy()
        );

        assertEquals(
                4,
                result.sources().size()
        );
    }

    // ==========================================
    // TEST 06 — NO RELEVANT CONTEXT
    // ==========================================

    @Test
    void noRelevantContext() throws Exception {

        var result = ask(
                "zqxwunrelatedfictionalterm"
        );

        assertFalse(
                result.relevantContextFound()
        );

        assertTrue(
                result.chunks().isEmpty()
        );
    }

    // ==========================================
    // TEST 07 — BLANK QUESTION
    // ==========================================

    @Test
    void blankQuestionRejected() {

        var ex = assertThrows(
                ResponseStatusException.class,
                () -> ask(" ")
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                ex.getStatusCode()
        );
    }

    // ==========================================
    // TEST 08 — LONG QUESTION
    // ==========================================

    @Test
    void invalidLongQuestionRejected() {

        var ex = assertThrows(
                ResponseStatusException.class,

                () -> ask("x".repeat(10000))
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                ex.getStatusCode()
        );
    }

    // ==========================================
    // TEST 09 — CROSS-USER SECURITY
    // ==========================================

    @Test
    void crossUserIsolated() {

        loginAs(
                "another-"
                        + UUID.randomUUID()
                        + "@example.test"
        );

        var ex = assertThrows(
                ResponseStatusException.class,

                () -> ask("ORION742")
        );

        assertEquals(
                HttpStatus.NOT_FOUND,
                ex.getStatusCode()
        );
    }

    // ==========================================
    // TEST 10 — UNAUTHENTICATED ACCESS
    // ==========================================

    @Test
    void unauthenticatedRejected() {

        SecurityContextHolder.clearContext();

        var ex = assertThrows(
                ResponseStatusException.class,

                () -> ask("binary search")
        );

        assertEquals(
                HttpStatus.UNAUTHORIZED,
                ex.getStatusCode()
        );
    }

    // ==========================================
    // TEST 11 — CACHE REUSE
    // ==========================================

    @Test
    void cachedIndexReused() throws Exception {

        assertTrue(
                index.prepare(
                        documentId,
                        event -> {}
                ).cacheHit()
        );
    }

    // ==========================================
    // TEST 12 — CONSISTENT RETRIEVAL
    // ==========================================

    @Test
    void stableRetrieval() throws Exception {

        assertEquals(
                ask("ORION742").chunks(),
                ask("ORION742").chunks()
        );
    }

    // ==========================================
    // TEST 13 — CHUNK METADATA
    // ==========================================

    @Test
    void chunksAndSourcesHaveValidMetadata()
            throws Exception {

        var result = ask("summarize");

        assertTrue(
                result.contextCharacters() <= 24000
        );

        assertTrue(
                result.selectedChunkCount() <= 12
        );

        for (var chunk : result.chunks()) {

            assertTrue(
                    chunk.pageNumber() >= 1
                            && chunk.pageNumber() <= 4
            );

            assertTrue(
                    chunk.endOffset() > chunk.startOffset()
            );

            assertTrue(
                    chunk.characterCount() > 0
            );

            assertFalse(
                    chunk.text().isBlank()
            );
        }
    }

    // ==========================================
    // TEST 14 — SEARCH VECTOR INTEGRITY
    // ==========================================

    @Test
    void searchVectorsAreValid() {

        Long invalid = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM document_chunks c

                JOIN document_indexes i
                    ON i.id = c.index_id

                WHERE i.document_id = ?

                AND c.search_vector <>
                    to_tsvector('simple', c.content)
                """,

                Long.class,

                documentId
        );

        assertEquals(
                0L,
                invalid
        );
    }

    // ==========================================
    // TEST 15 — INDEX READINESS
    // ==========================================

    @Test
    void documentReady() throws Exception {

        assertTrue(
                index.isReady(documentId)
        );

        assertEquals(
                4,
                index.getReadyIndex(
                        documentId
                ).totalPages()
        );

        assertEquals(
                4L,
                index.getReadyIndex(
                        documentId
                ).totalChunks()
        );
    }
}