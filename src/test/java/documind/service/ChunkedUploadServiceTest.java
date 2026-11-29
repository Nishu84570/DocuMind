package documind.service;

import documind.dto.UploadInitRequest;
import documind.dto.UploadInitResponse;

import documind.dto.UploadCompleteResponse;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import java.security.MessageDigest;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class ChunkedUploadServiceTest {

    private static final int CHUNK_SIZE =
            8 * 1024 * 1024;

    private static final long MAX_FILE_SIZE =
            1024L * 1024L * 1024L;

    private static final byte[] PDF_BYTES =
            "%PDF-1.7\nDocuMind Upload Test\n%%EOF"
                    .getBytes(StandardCharsets.US_ASCII);

    @TempDir
    Path tempDirectory;

    private FileValidationService validationService;

    private DocumentStorageService storageService;

    private ChunkedUploadService uploadService;

    private Path uploadRoot;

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
                        tempDirectory
                                .resolve("documents")
                                .toString()
                );

        uploadRoot =
                tempDirectory.resolve("uploads");

        uploadService =
                new ChunkedUploadService(
                        validationService,
                        storageService,
                        uploadRoot.toString()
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

        var authentication =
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
       SHA-256 HELPER
       ========================================== */

    private String sha256(byte[] bytes)
            throws Exception {

        return HexFormat.of().formatHex(
                MessageDigest
                        .getInstance("SHA-256")
                        .digest(bytes)
        );
    }

    /* ==========================================
       REQUEST HELPER
       ========================================== */

    private UploadInitRequest createRequest(
            byte[] bytes
    ) throws Exception {

        return new UploadInitRequest(
                "sample.pdf",
                (long) bytes.length,
                sha256(bytes)
        );
    }

    private UploadInitResponse initialize()
            throws Exception {

        return uploadService.initialize(
                createRequest(PDF_BYTES)
        );
    }

    /* ==========================================
       CHUNK HELPER
       ========================================== */

    private MockMultipartFile createChunk(
            byte[] bytes
    ) {

        return new MockMultipartFile(
                "chunk",
                "chunk.bin",
                "application/octet-stream",
                bytes
        );
    }

    /* ==========================================
       MULTI-CHUNK DOCUMENT HELPER
       ========================================== */

    private byte[] createLargeDocument() {

        byte[] bytes =
                new byte[CHUNK_SIZE + 1024];

        Arrays.fill(bytes, (byte) 'A');

        byte[] header =
                "%PDF-1.7\n".getBytes(
                        StandardCharsets.US_ASCII
                );

        System.arraycopy(
                header,
                0,
                bytes,
                0,
                header.length
        );

        return bytes;
    }

    private byte[] getChunk(
            byte[] bytes,
            int index
    ) {

        int start = index * CHUNK_SIZE;

        int end = Math.min(
                start + CHUNK_SIZE,
                bytes.length
        );

        return Arrays.copyOfRange(
                bytes,
                start,
                end
        );
    }

    private UploadCompleteResponse uploadSmallPdf()
            throws Exception {

        var initialized = initialize();

        uploadService.uploadChunk(
                initialized.uploadId(),
                0,
                createChunk(PDF_BYTES)
        );

        return uploadService.complete(
                initialized.uploadId()
        );
    }

    private void assertHttpStatus(
            int expected,
            ResponseStatusException exception
    ) {

        assertEquals(
                expected,
                exception.getStatusCode().value()
        );
    }

    /* ==========================================
       TEST 1: INITIALIZE UPLOAD
       ========================================== */

    @Test
    void shouldInitializeUpload()
            throws Exception {

        var result = initialize();

        assertNotNull(result.uploadId());

        assertNull(result.documentId());

        assertFalse(result.cacheHit());

        assertFalse(result.resumed());

        assertEquals(
                "INITIALIZED",
                result.status()
        );

        assertEquals(
                CHUNK_SIZE,
                result.chunkSizeBytes()
        );

        assertEquals(1, result.totalChunks());

        assertTrue(
                result.uploadedChunks().isEmpty()
        );

        assertNotNull(result.expiresAt());
    }

    /* ==========================================
       TEST 2: CHUNK COUNT CALCULATION
       ========================================== */

    @Test
    void shouldCalculateChunkCount()
            throws Exception {

        byte[] bytes = createLargeDocument();

        var result = uploadService.initialize(
                createRequest(bytes)
        );

        assertEquals(2, result.totalChunks());

        assertEquals(
                bytes.length,
                result.fileSizeBytes()
        );
    }

    /* ==========================================
       TEST 3: INITIAL PROGRESS
       ========================================== */

    @Test
    void shouldReturnInitialProgress()
            throws Exception {

        var initialized = initialize();

        var status = uploadService.getStatus(
                initialized.uploadId()
        );

        assertEquals(0, status.receivedChunks());

        assertEquals(0L, status.uploadedBytes());

        assertEquals(
                0.0,
                status.progressPercentage(),
                0.001
        );

        assertEquals(
                List.of(0),
                status.missingChunks()
        );
    }

    /* ==========================================
       TEST 4: RECEIVE CHUNK
       ========================================== */

    @Test
    void shouldReceiveChunk()
            throws Exception {

        var initialized = initialize();

        var status = uploadService.uploadChunk(
                initialized.uploadId(),
                0,
                createChunk(PDF_BYTES)
        );

        assertEquals(
                "UPLOADING",
                status.status()
        );

        assertEquals(1, status.receivedChunks());

        assertEquals(
                PDF_BYTES.length,
                status.uploadedBytes()
        );

        assertEquals(
                100.0,
                status.progressPercentage(),
                0.001
        );

        assertTrue(
                status.missingChunks().isEmpty()
        );
    }

    /* ==========================================
       TEST 5: COMPLETE DOCUMENT
       ========================================== */

    @Test
    void shouldCompleteDocument()
            throws Exception {

        var result = uploadSmallPdf();

        assertEquals(
                "COMPLETED",
                result.status()
        );

        assertTrue(result.integrityVerified());

        assertEquals(
                sha256(PDF_BYTES),
                result.documentId()
        );

        assertTrue(
                storageService.exists(
                        result.documentId()
                )
        );

        assertArrayEquals(
                PDF_BYTES,
                Files.readAllBytes(
                        storageService.getDocumentPath(
                                result.documentId()
                        )
                )
        );
    }

    /* ==========================================
       TEST 6: MULTI-CHUNK ASSEMBLY
       ========================================== */

    @Test
    void shouldAssembleMultipleChunks()
            throws Exception {

        byte[] bytes = createLargeDocument();

        var initialized =
                uploadService.initialize(
                        createRequest(bytes)
                );

        uploadService.uploadChunk(
                initialized.uploadId(),
                0,
                createChunk(getChunk(bytes, 0))
        );

        uploadService.uploadChunk(
                initialized.uploadId(),
                1,
                createChunk(getChunk(bytes, 1))
        );

        var result = uploadService.complete(
                initialized.uploadId()
        );

        assertTrue(result.integrityVerified());

        assertEquals(
                sha256(bytes),
                result.sha256()
        );

        assertArrayEquals(
                bytes,
                Files.readAllBytes(
                        storageService.getDocumentPath(
                                result.documentId()
                        )
                )
        );
    }

    /* ==========================================
       TEST 7: OUT-OF-ORDER CHUNKS
       ========================================== */

    @Test
    void shouldAcceptOutOfOrderChunks()
            throws Exception {

        byte[] bytes = createLargeDocument();

        var initialized =
                uploadService.initialize(
                        createRequest(bytes)
                );

        uploadService.uploadChunk(
                initialized.uploadId(),
                1,
                createChunk(getChunk(bytes, 1))
        );

        var status = uploadService.getStatus(
                initialized.uploadId()
        );

        assertEquals(
                List.of(1),
                status.uploadedChunks()
        );

        assertEquals(
                List.of(0),
                status.missingChunks()
        );

        uploadService.uploadChunk(
                initialized.uploadId(),
                0,
                createChunk(getChunk(bytes, 0))
        );

        var result = uploadService.complete(
                initialized.uploadId()
        );

        assertTrue(result.integrityVerified());
    }

    /* ==========================================
       TEST 8: RESUME EXISTING SESSION
       ========================================== */

    @Test
    void shouldResumeIncompleteUpload()
            throws Exception {

        byte[] bytes = createLargeDocument();

        var request = createRequest(bytes);

        var first =
                uploadService.initialize(request);

        uploadService.uploadChunk(
                first.uploadId(),
                0,
                createChunk(getChunk(bytes, 0))
        );

        var resumed =
                uploadService.initialize(request);

        assertTrue(resumed.resumed());

        assertEquals(
                first.uploadId(),
                resumed.uploadId()
        );

        assertEquals(
                List.of(0),
                resumed.uploadedChunks()
        );

        uploadService.uploadChunk(
                resumed.uploadId(),
                1,
                createChunk(getChunk(bytes, 1))
        );

        assertTrue(
                uploadService.complete(
                        resumed.uploadId()
                ).integrityVerified()
        );
    }

    /* ==========================================
       TEST 9: DUPLICATE CHUNK RETRY
       ========================================== */

    @Test
    void shouldAcceptIdenticalChunkRetry()
            throws Exception {

        var initialized = initialize();

        uploadService.uploadChunk(
                initialized.uploadId(),
                0,
                createChunk(PDF_BYTES)
        );

        var repeated = uploadService.uploadChunk(
                initialized.uploadId(),
                0,
                createChunk(PDF_BYTES)
        );

        assertEquals(
                1,
                repeated.receivedChunks()
        );

        assertEquals(
                PDF_BYTES.length,
                repeated.uploadedBytes()
        );
    }

    /* ==========================================
       TEST 10: CONFLICTING CHUNK RETRY
       ========================================== */

    @Test
    void shouldRejectConflictingChunk()
            throws Exception {

        var initialized = initialize();

        uploadService.uploadChunk(
                initialized.uploadId(),
                0,
                createChunk(PDF_BYTES)
        );

        byte[] modified = PDF_BYTES.clone();

        modified[modified.length - 1] ^= 1;

        var exception = assertThrows(
                ResponseStatusException.class,
                () -> uploadService.uploadChunk(
                        initialized.uploadId(),
                        0,
                        createChunk(modified)
                )
        );

        assertHttpStatus(409, exception);

        assertTrue(
                uploadService.complete(
                        initialized.uploadId()
                ).integrityVerified()
        );
    }

    /* ==========================================
       TEST 11: INVALID CHUNK INDEX
       ========================================== */

    @Test
    void shouldRejectInvalidChunkIndex()
            throws Exception {

        var initialized = initialize();

        assertThrows(
                IllegalArgumentException.class,
                () -> uploadService.uploadChunk(
                        initialized.uploadId(),
                        -1,
                        createChunk(PDF_BYTES)
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> uploadService.uploadChunk(
                        initialized.uploadId(),
                        1,
                        createChunk(PDF_BYTES)
                )
        );
    }

    /* ==========================================
       TEST 12: INVALID CHUNK SIZE
       ========================================== */

    @Test
    void shouldRejectInvalidChunkSize()
            throws Exception {

        var initialized = initialize();

        assertThrows(
                IllegalArgumentException.class,
                () -> uploadService.uploadChunk(
                        initialized.uploadId(),
                        0,
                        createChunk(new byte[]{1, 2})
                )
        );
    }

    /* ==========================================
       TEST 13: MISSING CHUNKS
       ========================================== */

    @Test
    void shouldRejectIncompleteUpload()
            throws Exception {

        var initialized = initialize();

        var exception = assertThrows(
                ResponseStatusException.class,
                () -> uploadService.complete(
                        initialized.uploadId()
                )
        );

        assertHttpStatus(409, exception);
    }

    /* ==========================================
       TEST 14: SHA-256 INTEGRITY FAILURE
       ========================================== */

    @Test
    void shouldRejectIncorrectFingerprint()
            throws Exception {

        var request = new UploadInitRequest(
                "sample.pdf",
                (long) PDF_BYTES.length,
                "a".repeat(64)
        );

        var initialized =
                uploadService.initialize(request);

        uploadService.uploadChunk(
                initialized.uploadId(),
                0,
                createChunk(PDF_BYTES)
        );

        var exception = assertThrows(
                ResponseStatusException.class,
                () -> uploadService.complete(
                        initialized.uploadId()
                )
        );

        assertHttpStatus(422, exception);

        assertEquals(
                "FAILED",
                uploadService.getStatus(
                        initialized.uploadId()
                ).status()
        );

        assertFalse(
                storageService.exists(
                        request.sha256()
                )
        );

        assertFalse(
                storageService.exists(
                        sha256(PDF_BYTES)
                )
        );
    }

    /* ==========================================
       TEST 15: INVALID PDF HEADER
       ========================================== */

    @Test
    void shouldRejectInvalidPdfDuringCompletion()
            throws Exception {

        byte[] invalid =
                "This is not a PDF"
                        .getBytes(
                                StandardCharsets.US_ASCII
                        );

        var initialized =
                uploadService.initialize(
                        createRequest(invalid)
                );

        uploadService.uploadChunk(
                initialized.uploadId(),
                0,
                createChunk(invalid)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> uploadService.complete(
                        initialized.uploadId()
                )
        );

        assertFalse(
                storageService.exists(
                        sha256(invalid)
                )
        );
    }

    /* ==========================================
       TEST 16: PRE-UPLOAD CACHE HIT
       ========================================== */

    @Test
    void shouldSkipUploadForCachedDocument()
            throws Exception {

        var completed = uploadSmallPdf();

        var cached = initialize();

        assertTrue(cached.cacheHit());

        assertFalse(cached.resumed());

        assertNull(cached.uploadId());

        assertEquals(
                "COMPLETED",
                cached.status()
        );

        assertEquals(
                completed.documentId(),
                cached.documentId()
        );
    }

    /* ==========================================
       TEST 17: CACHE AFTER SERVICE RECREATION
       ========================================== */

    @Test
    void shouldReuseStoredDocumentAfterRecreation()
            throws Exception {

        var completed = uploadSmallPdf();

        var recreated =
                new ChunkedUploadService(
                        validationService,
                        storageService,
                        uploadRoot.toString()
                );

        var cached = recreated.initialize(
                createRequest(PDF_BYTES)
        );

        assertTrue(cached.cacheHit());

        assertEquals(
                completed.documentId(),
                cached.documentId()
        );
    }

    /* ==========================================
       TEST 18: IDEMPOTENT COMPLETION
       ========================================== */

    @Test
    void shouldReturnSameCompletionResponse()
            throws Exception {

        var completed = uploadSmallPdf();

        var repeated = uploadService.complete(
                completed.uploadId()
        );

        assertEquals(completed, repeated);
    }

    /* ==========================================
       TEST 19: COMPLETED STATUS
       ========================================== */

    @Test
    void shouldReportCompletedProgress()
            throws Exception {

        var completed = uploadSmallPdf();

        var status = uploadService.getStatus(
                completed.uploadId()
        );

        assertEquals(
                "COMPLETED",
                status.status()
        );

        assertEquals(
                100.0,
                status.progressPercentage(),
                0.001
        );

        assertEquals(
                completed.documentId(),
                status.documentId()
        );

        assertTrue(
                status.missingChunks().isEmpty()
        );
    }

    /* ==========================================
       TEST 20: USER ISOLATION
       ========================================== */

    @Test
    void shouldPreventCrossUserUploadAccess()
            throws Exception {

        var initialized = initialize();

        authenticate("user2@example.com");

        var statusError = assertThrows(
                ResponseStatusException.class,
                () -> uploadService.getStatus(
                        initialized.uploadId()
                )
        );

        assertHttpStatus(404, statusError);

        var uploadError = assertThrows(
                ResponseStatusException.class,
                () -> uploadService.uploadChunk(
                        initialized.uploadId(),
                        0,
                        createChunk(PDF_BYTES)
                )
        );

        assertHttpStatus(404, uploadError);

        var completionError = assertThrows(
                ResponseStatusException.class,
                () -> uploadService.complete(
                        initialized.uploadId()
                )
        );

        assertHttpStatus(404, completionError);

        var cancelError = assertThrows(
                ResponseStatusException.class,
                () -> uploadService.cancel(
                        initialized.uploadId()
                )
        );

        assertHttpStatus(404, cancelError);
    }

    /* ==========================================
       TEST 21: USER-SPECIFIC CACHE
       ========================================== */

    @Test
    void shouldNotReuseAnotherUsersDocument()
            throws Exception {

        uploadSmallPdf();

        authenticate("user2@example.com");

        var result = initialize();

        assertFalse(result.cacheHit());

        assertNotNull(result.uploadId());

        assertEquals(
                "INITIALIZED",
                result.status()
        );
    }

    /* ==========================================
       TEST 22: AUTHENTICATION REQUIRED
       ========================================== */

    @Test
    void shouldRejectUnauthenticatedRequests()
            throws Exception {

        var request = createRequest(PDF_BYTES);

        SecurityContextHolder.clearContext();

        assertThrows(
                AccessDeniedException.class,
                () -> uploadService.initialize(request)
        );
    }

    /* ==========================================
       TEST 23: CANCEL UPLOAD
       ========================================== */

    @Test
    void shouldCancelUpload()
            throws Exception {

        var initialized = initialize();

        uploadService.uploadChunk(
                initialized.uploadId(),
                0,
                createChunk(PDF_BYTES)
        );

        uploadService.cancel(
                initialized.uploadId()
        );

        assertFalse(
                Files.exists(
                        uploadRoot.resolve(
                                initialized.uploadId()
                        )
                )
        );

        var exception = assertThrows(
                ResponseStatusException.class,
                () -> uploadService.getStatus(
                        initialized.uploadId()
                )
        );

        assertHttpStatus(404, exception);
    }

    /* ==========================================
       TEST 24: COMPLETED UPLOAD CANNOT CANCEL
       ========================================== */

    @Test
    void shouldRejectCancellationAfterCompletion()
            throws Exception {

        var completed = uploadSmallPdf();

        var exception = assertThrows(
                ResponseStatusException.class,
                () -> uploadService.cancel(
                        completed.uploadId()
                )
        );

        assertHttpStatus(409, exception);

        assertTrue(
                storageService.exists(
                        completed.documentId()
                )
        );
    }

    /* ==========================================
       TEST 25: MAXIMUM FILE SIZE
       ========================================== */

    @Test
    void shouldRejectFileAboveOneGiB() {

        var request = new UploadInitRequest(
                "large.pdf",
                MAX_FILE_SIZE + 1,
                "a".repeat(64)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> uploadService.initialize(request)
        );
    }

    /* ==========================================
       TEST 26: INVALID SHA-256
       ========================================== */

    @Test
    void shouldRejectInvalidSha256() {

        var request = new UploadInitRequest(
                "sample.pdf",
                1024L,
                "invalid-hash"
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> uploadService.initialize(request)
        );
    }

    /* ==========================================
       TEST 27: USER SESSION LIMIT
       ========================================== */

    @Test
    void shouldEnforceActiveSessionLimit()
            throws Exception {

        uploadService.initialize(
                new UploadInitRequest(
                        "first.pdf",
                        1024L,
                        "a".repeat(64)
                )
        );

        uploadService.initialize(
                new UploadInitRequest(
                        "second.pdf",
                        1024L,
                        "b".repeat(64)
                )
        );

        var exception = assertThrows(
                ResponseStatusException.class,
                () -> uploadService.initialize(
                        new UploadInitRequest(
                                "third.pdf",
                                1024L,
                                "c".repeat(64)
                        )
                )
        );

        assertHttpStatus(429, exception);
    }

    /* ==========================================
       TEST 28: SESSION LIMIT AFTER CANCELLATION
       ========================================== */

    @Test
    void shouldAllowNewSessionAfterCancellation()
            throws Exception {

        var first = uploadService.initialize(
                new UploadInitRequest(
                        "first.pdf",
                        1024L,
                        "a".repeat(64)
                )
        );

        uploadService.initialize(
                new UploadInitRequest(
                        "second.pdf",
                        1024L,
                        "b".repeat(64)
                )
        );

        uploadService.cancel(first.uploadId());

        var third = uploadService.initialize(
                new UploadInitRequest(
                        "third.pdf",
                        1024L,
                        "c".repeat(64)
                )
        );

        assertNotNull(third.uploadId());
    }

    /* ==========================================
       TEST 29: TEMPORARY FILE CLEANUP
       ========================================== */

    @Test
    void shouldCleanChunksAfterCompletion()
            throws Exception {

        var completed = uploadSmallPdf();

        assertFalse(
                Files.exists(
                        uploadRoot.resolve(
                                completed.uploadId()
                        )
                )
        );

        try (Stream<Path> paths =
                     Files.walk(uploadRoot)) {

            long remainingFiles = paths
                    .filter(Files::isRegularFile)
                    .count();

            assertEquals(0, remainingFiles);
        }
    }

    /* ==========================================
       TEST 30: EXACT 1 GiB CHUNK BOUNDARY
       ========================================== */

    @Test
    void shouldCalculateOneGiBChunkBoundary()
            throws Exception {

        var request = new UploadInitRequest(
                "large.pdf",
                MAX_FILE_SIZE,
                "a".repeat(64)
        );

        var result =
                uploadService.initialize(request);

        assertEquals(
                128,
                result.totalChunks()
        );

        assertEquals(
                MAX_FILE_SIZE,
                result.fileSizeBytes()
        );

        uploadService.cancel(
                result.uploadId()
        );
    }
}