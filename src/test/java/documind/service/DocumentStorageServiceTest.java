package documind.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.springframework.mock.web.MockMultipartFile;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.io.IOException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import java.security.MessageDigest;

import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DocumentStorageServiceTest {

    @TempDir
    Path tempDirectory;

    private FileValidationService validationService;

    private DocumentStorageService storageService;

    private static final byte[] PDF_BYTES =
            "%PDF-1.7\nDocuMind Test Document\n%%EOF"
                    .getBytes(StandardCharsets.US_ASCII);

    private static final byte[] SECOND_PDF_BYTES =
            "%PDF-1.7\nDifferent Document\n%%EOF"
                    .getBytes(StandardCharsets.US_ASCII);

    /* ==========================================
       TEST SETUP
       ========================================== */

    @BeforeEach
    void setUp() throws IOException {

        validationService =
                new FileValidationService();

        storageService =
                new DocumentStorageService(

                        validationService,

                        tempDirectory.toString()
                );

        authenticate("user1@example.com");
    }

    @AfterEach
    void tearDown() {

        SecurityContextHolder.clearContext();
    }

    /* ==========================================
       AUTHENTICATION HELPER
       ========================================== */

    private void authenticate(String email) {

        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(

                        email,

                        null,

                        List.of(
                                new SimpleGrantedAuthority(
                                        "ROLE_USER"
                                )
                        )
                );

        SecurityContextHolder.getContext()
                .setAuthentication(authentication);
    }

    /* ==========================================
       PDF CREATION HELPER
       ========================================== */

    private MockMultipartFile createPdf(
            String fileName,
            byte[] content
    ) {

        return new MockMultipartFile(

                "file",

                fileName,

                "application/pdf",

                content
        );
    }

    private MockMultipartFile createPdf() {

        return createPdf(
                "sample.pdf",
                PDF_BYTES
        );
    }

    /* ==========================================
       FILE COUNT HELPER
       ========================================== */

    private long countFilesWithSuffix(
            String suffix
    ) throws IOException {

        try (
                Stream<Path> paths =
                        Files.walk(tempDirectory)
        ) {

            return paths

                    .filter(Files::isRegularFile)

                    .filter(path ->
                            path.getFileName()
                                    .toString()
                                    .endsWith(suffix)
                    )

                    .count();
        }
    }

    /* ==========================================
       TEST 1: FIRST DOCUMENT STORAGE
       ========================================== */

    @Test
    void shouldStoreNewDocument()
            throws Exception {

        DocumentStorageService.StoredDocument result =
                storageService.store(createPdf());

        assertNotNull(result);

        assertNotNull(result.documentId());

        assertFalse(result.cacheHit());

        assertEquals(
                PDF_BYTES.length,
                result.sizeBytes()
        );

        assertEquals(
                "sample.pdf",
                result.fileName()
        );

        assertTrue(
                storageService.exists(
                        result.documentId()
                )
        );

        assertEquals(
                1,
                countFilesWithSuffix(".pdf")
        );
    }

    /* ==========================================
       TEST 2: STORED CONTENT INTEGRITY
       ========================================== */

    @Test
    void shouldPreserveOriginalPdfContent()
            throws Exception {

        var result =
                storageService.store(createPdf());

        Path storedPath =
                storageService.getDocumentPath(
                        result.documentId()
                );

        assertArrayEquals(

                PDF_BYTES,

                Files.readAllBytes(storedPath)
        );
    }

    /* ==========================================
       TEST 3: SHA-256 DOCUMENT IDENTIFIER
       ========================================== */

    @Test
    void shouldGenerateCorrectDocumentId()
            throws Exception {

        String expectedHash =
                HexFormat.of().formatHex(

                        MessageDigest
                                .getInstance("SHA-256")
                                .digest(PDF_BYTES)
                );

        var result =
                storageService.store(createPdf());

        assertEquals(
                expectedHash,
                result.documentId()
        );

        assertEquals(
                expectedHash,
                result.sha256()
        );

        assertEquals(
                64,
                result.documentId().length()
        );
    }

    /* ==========================================
       TEST 4: DUPLICATE DOCUMENT CACHE HIT
       ========================================== */

    @Test
    void shouldReuseDuplicateDocument()
            throws Exception {

        var first =
                storageService.store(createPdf());

        var second =
                storageService.store(createPdf());

        assertFalse(first.cacheHit());

        assertTrue(second.cacheHit());

        assertEquals(

                first.documentId(),

                second.documentId()
        );

        assertEquals(
                1,
                countFilesWithSuffix(".pdf")
        );

        assertEquals(
                0,
                countFilesWithSuffix(".part")
        );
    }

    /* ==========================================
       TEST 5: RENAMED PDF DEDUPLICATION
       ========================================== */

    @Test
    void shouldReuseDocumentAfterFilenameChange()
            throws Exception {

        var first =
                storageService.store(

                        createPdf(
                                "java.pdf",
                                PDF_BYTES
                        )
                );

        var second =
                storageService.store(

                        createPdf(
                                "java-notes.pdf",
                                PDF_BYTES
                        )
                );

        assertTrue(second.cacheHit());

        assertEquals(

                first.documentId(),

                second.documentId()
        );

        assertEquals(
                "java-notes.pdf",
                second.fileName()
        );

        assertEquals(
                1,
                countFilesWithSuffix(".pdf")
        );
    }

    /* ==========================================
       TEST 6: DIFFERENT DOCUMENT CACHE MISS
       ========================================== */

    @Test
    void shouldStoreDifferentDocumentsSeparately()
            throws Exception {

        var first =
                storageService.store(createPdf());

        var second =
                storageService.store(

                        createPdf(
                                "second.pdf",
                                SECOND_PDF_BYTES
                        )
                );

        assertFalse(first.cacheHit());

        assertFalse(second.cacheHit());

        assertNotEquals(

                first.documentId(),

                second.documentId()
        );

        assertEquals(
                2,
                countFilesWithSuffix(".pdf")
        );
    }

    /* ==========================================
       TEST 7: CACHE SURVIVES SERVICE RECREATION
       ========================================== */

    @Test
    void shouldReuseDocumentAfterServiceRecreation()
            throws Exception {

        var first =
                storageService.store(createPdf());

        DocumentStorageService recreatedService =
                new DocumentStorageService(

                        validationService,

                        tempDirectory.toString()
                );

        var second =
                recreatedService.store(createPdf());

        assertTrue(second.cacheHit());

        assertEquals(

                first.documentId(),

                second.documentId()
        );

        assertTrue(
                recreatedService.exists(
                        first.documentId()
                )
        );

        assertEquals(
                1,
                countFilesWithSuffix(".pdf")
        );
    }

    /* ==========================================
       TEST 8: USER DOCUMENT ISOLATION
       ========================================== */

    @Test
    void shouldPreventCrossUserDocumentAccess()
            throws Exception {

        var document =
                storageService.store(createPdf());

        authenticate("user2@example.com");

        assertFalse(
                storageService.exists(
                        document.documentId()
                )
        );

        assertThrows(

                IllegalArgumentException.class,

                () -> storageService.getDocumentPath(
                        document.documentId()
                )
        );
    }

    /* ==========================================
       TEST 9: USER-SPECIFIC DEDUPLICATION
       ========================================== */

    @Test
    void shouldKeepIdenticalDocumentsIsolatedByUser()
            throws Exception {

        var first =
                storageService.store(createPdf());

        Path firstPath =
                storageService.getDocumentPath(
                        first.documentId()
                );

        authenticate("user2@example.com");

        var second =
                storageService.store(createPdf());

        Path secondPath =
                storageService.getDocumentPath(
                        second.documentId()
                );

        assertFalse(first.cacheHit());

        assertFalse(second.cacheHit());

        assertEquals(

                first.documentId(),

                second.documentId()
        );

        assertNotEquals(
                firstPath,
                secondPath
        );

        assertEquals(
                2,
                countFilesWithSuffix(".pdf")
        );
    }

    /* ==========================================
       TEST 10: UNAUTHENTICATED STORAGE
       ========================================== */

    @Test
    void shouldRejectUnauthenticatedStorage() {

        SecurityContextHolder.clearContext();

        assertThrows(

                AccessDeniedException.class,

                () -> storageService.store(createPdf())
        );
    }

    /* ==========================================
       TEST 11: UNAUTHENTICATED DOCUMENT ACCESS
       ========================================== */

    @Test
    void shouldRejectUnauthenticatedDocumentAccess()
            throws Exception {

        var result =
                storageService.store(createPdf());

        SecurityContextHolder.clearContext();

        assertThrows(

                AccessDeniedException.class,

                () -> storageService.getDocumentPath(
                        result.documentId()
                )
        );

        assertThrows(

                AccessDeniedException.class,

                () -> storageService.exists(
                        result.documentId()
                )
        );
    }

    /* ==========================================
       TEST 12: PATH TRAVERSAL PROTECTION
       ========================================== */

    @Test
    void shouldRejectInvalidDocumentIdentifiers()
            throws Exception {

        storageService.store(createPdf());

        List<String> invalidIds = List.of(

                "../secret",

                "../../application.properties",

                "C:\\Windows\\system32",

                "invalid-document-id",

                "",

                "a".repeat(65)
        );

        for (String id : invalidIds) {

            assertThrows(

                    IllegalArgumentException.class,

                    () -> storageService.getDocumentPath(id)
            );

            assertThrows(

                    IllegalArgumentException.class,

                    () -> storageService.exists(id)
            );
        }
    }

    /* ==========================================
       TEST 13: INVALID PDF REJECTION
       ========================================== */

    @Test
    void shouldRejectInvalidPdfWithoutStoringFile()
            throws Exception {

        MockMultipartFile invalidPdf =
                createPdf(

                        "invalid.pdf",

                        "Not a PDF".getBytes(
                                StandardCharsets.US_ASCII
                        )
                );

        assertThrows(

                IllegalArgumentException.class,

                () -> storageService.store(invalidPdf)
        );

        assertEquals(
                0,
                countFilesWithSuffix(".pdf")
        );

        assertEquals(
                0,
                countFilesWithSuffix(".part")
        );
    }

    /* ==========================================
       TEST 14: FAILED UPLOAD CLEANUP
       ========================================== */

    @Test
    void shouldCleanTemporaryFileAfterIncompleteUpload()
            throws Exception {

        MockMultipartFile incompleteFile =
                spy(createPdf());

        when(incompleteFile.getSize())
                .thenReturn(
                        (long) PDF_BYTES.length + 100
                );

        assertThrows(

                IOException.class,

                () -> storageService.store(incompleteFile)
        );

        assertEquals(
                0,
                countFilesWithSuffix(".part")
        );

        assertEquals(
                0,
                countFilesWithSuffix(".pdf")
        );

        // Verify that storage still works after failure.

        var result =
                storageService.store(createPdf());

        assertNotNull(result);

        assertFalse(result.cacheHit());
    }

    /* ==========================================
       TEST 15: NO FULL BYTE ARRAY LOADING
       ========================================== */

    @Test
    void shouldStorePdfWithoutCallingGetBytes()
            throws Exception {

        MockMultipartFile file =
                spy(createPdf());

        var result =
                storageService.store(file);

        assertNotNull(result);

        verify(file, never()).getBytes();

        verify(
                file,
                atLeastOnce()
        ).getInputStream();
    }

    /* ==========================================
       TEST 16: MISSING DOCUMENT
       ========================================== */

    @Test
    void shouldRejectMissingDocument()
            throws Exception {

        String missingId =
                "a".repeat(64);

        assertFalse(
                storageService.exists(missingId)
        );

        assertThrows(

                IllegalArgumentException.class,

                () -> storageService.getDocumentPath(
                        missingId
                )
        );
    }

    /* ==========================================
       TEST 17: REJECT FILE ABOVE ONE GIB
       ========================================== */

    @Test
    void shouldRejectOversizedPdf()
            throws Exception {

        MockMultipartFile oversized =
                mock(MockMultipartFile.class);

        when(oversized.isEmpty())
                .thenReturn(false);

        when(oversized.getSize())
                .thenReturn(
                        1024L * 1024L * 1024L + 1
                );

        assertThrows(

                IllegalArgumentException.class,

                () -> storageService.store(oversized)
        );

        verify(
                oversized,
                never()
        ).getInputStream();

        verify(
                oversized,
                never()
        ).getBytes();

        assertEquals(
                0,
                countFilesWithSuffix(".pdf")
        );
    }

    /* ==========================================
       TEST 18: SAFE DISPLAY FILENAME
       ========================================== */

    @Test
    void shouldSanitizeUploadedFilename()
            throws Exception {

        var result =
                storageService.store(

                        createPdf(

                                "../../unsafe.pdf",

                                PDF_BYTES
                        )
                );

        assertEquals(

                "unsafe.pdf",

                result.fileName()
        );

        Path path =
                storageService.getDocumentPath(
                        result.documentId()
                );

        assertEquals(

                result.documentId() + ".pdf",

                path.getFileName().toString()
        );
    }

    /* ==========================================
       TEST 19: SUCCESSFUL UPLOAD CLEANUP
       ========================================== */

    @Test
    void shouldNotLeaveTemporaryFilesAfterSuccess()
            throws Exception {

        storageService.store(createPdf());

        assertEquals(
                0,
                countFilesWithSuffix(".part")
        );

        assertEquals(
                1,
                countFilesWithSuffix(".pdf")
        );
    }

    /* ==========================================
       TEST 20: STORAGE RESPONSE METADATA
       ========================================== */

    @Test
    void shouldReturnValidStorageMetadata()
            throws Exception {

        var result =
                storageService.store(createPdf());

        assertTrue(
                result.storageTimeMs() >= 0
        );

        assertTrue(
                result.sizeBytes() > 0
        );

        assertTrue(
                result.sha256().matches(
                        "[a-f0-9]{64}"
                )
        );

        assertEquals(

                result.sha256(),

                result.documentId()
        );
    }
}