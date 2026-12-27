
package documind.service;

import documind.config.PdfUploadLimits;

import documind.dto.UploadInitRequest;
import documind.dto.UploadInitResponse;
import documind.dto.UploadStatusResponse;
import documind.dto.UploadCompleteResponse;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.BufferedOutputStream;
import java.io.UncheckedIOException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;

import java.time.Instant;
import java.time.Duration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.Comparator;
import java.util.Map;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

@Slf4j
@Service
public class ChunkedUploadService {

    /* ==========================================
       CONFIGURATION
       ========================================== */

    private static final long MIB = 1024L * 1024L;

    private static final long MAX_FILE_SIZE = PdfUploadLimits.MAX_BYTES;

    private static final int CHUNK_SIZE =
            8 * 1024 * 1024;

    private static final int BUFFER_SIZE =
            256 * 1024;

    private static final int MAX_USER_SESSIONS = 2;

    private static final int MAX_GLOBAL_SESSIONS = 32;

    private static final Duration SESSION_TTL =
            Duration.ofHours(24);

    @Value("${DOCUMIND_MIN_FREE_SPACE_MIB:512}")
    private long minFreeSpaceMiB = 512L;

    /* ==========================================
       CLEANUP CONFIGURATION
       ========================================== */

    private static final int CLEANUP_MAX_ATTEMPTS = 5;

    private static final long CLEANUP_INITIAL_DELAY_MS =
            50L;

    private final Path uploadRoot;

    private final FileValidationService validationService;

    private final DocumentStorageService storageService;

    private final Map<String, UploadSession> sessions =
            new ConcurrentHashMap<>();

    private final Object initializationLock =
            new Object();

    /* ==========================================
       CONSTRUCTOR
       ========================================== */

    public ChunkedUploadService(
            FileValidationService validationService,
            DocumentStorageService storageService,

            @Value("${documind.upload.root:./storage/uploads}")
            String uploadRoot

    ) throws IOException {

        this.validationService = validationService;

        this.storageService = storageService;

        this.uploadRoot = Path.of(uploadRoot)
                .toAbsolutePath()
                .normalize();

        Files.createDirectories(this.uploadRoot);

        if (!Files.isDirectory(
                this.uploadRoot,
                LinkOption.NOFOLLOW_LINKS
        )) {

            throw new IOException(
                    "Invalid upload storage directory."
            );
        }

        log.info(
                "Chunked upload engine initialized. "
                        + "Max PDF bytes: {}, "
                        + "Chunk bytes: {}, "
                        + "Session TTL hours: {}, "
                        + "Cleanup attempts: {}",

                MAX_FILE_SIZE,
                CHUNK_SIZE,
                SESSION_TTL.toHours(),
                CLEANUP_MAX_ATTEMPTS
        );
    }

    /* ==========================================
       UPLOAD SESSION MODEL
       ========================================== */

    private static final class UploadSession {

        private final String uploadId;

        private final String owner;

        private final String fileName;

        private final long fileSize;

        private final String sha256;

        private final int totalChunks;

        private final Path directory;

        private final Instant createdAt;

        private Instant updatedAt;

        private Instant expiresAt;

        private String status = "INITIALIZED";

        private UploadCompleteResponse completedResponse;

        private UploadSession(
                String uploadId,
                String owner,
                String fileName,
                long fileSize,
                String sha256,
                Path directory
        ) {

            this.uploadId = uploadId;

            this.owner = owner;

            this.fileName = fileName;

            this.fileSize = fileSize;

            this.sha256 = sha256;

            this.directory = directory;

            this.totalChunks = (int) (
                    (fileSize + CHUNK_SIZE - 1)
                            / CHUNK_SIZE
            );

            this.createdAt = Instant.now();

            touch();
        }

        private void touch() {

            updatedAt = Instant.now();

            expiresAt = updatedAt.plus(SESSION_TTL);
        }

        private boolean isExpired() {

            return !Instant.now().isBefore(expiresAt);
        }
    }

    /* ==========================================
       INITIALIZE OR RESUME UPLOAD
       ========================================== */

    public UploadInitResponse initialize(
            UploadInitRequest request
    ) throws IOException {

        String owner = currentUser();

        validateInitRequest(request);

        String sha256 = request.sha256()
                .toLowerCase(Locale.ROOT);

        String fileName =
                validationService.sanitizeFileName(
                        request.fileName()
                );

        long fileSize = request.fileSizeBytes();

        synchronized (initializationLock) {

            cleanupExpiredSessions();

            /* ==================================
               EXISTING DOCUMENT CACHE CHECK
               ================================== */

            if (storageService.exists(sha256)) {

                Path existing =
                        storageService.getDocumentPath(
                                sha256
                        );

                if (Files.size(existing) != fileSize) {

                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Stored document size mismatch."
                    );
                }

                log.info(
                        "Upload initialization cache HIT. "
                                + "PDF bytes: {}",
                        fileSize
                );

                return new UploadInitResponse(
                        null,
                        sha256,
                        fileName,
                        fileSize,
                        CHUNK_SIZE,

                        (int) (
                                (fileSize + CHUNK_SIZE - 1)
                                        / CHUNK_SIZE
                        ),

                        List.of(),
                        true,
                        false,
                        "COMPLETED",
                        null,
                        "Document already exists."
                );
            }

            /* ==================================
               RESUME EXISTING SESSION
               ================================== */

            for (UploadSession session : sessions.values()) {

                synchronized (session) {

                    if (
                            session.owner.equals(owner)
                            && session.sha256.equals(sha256)
                            && session.fileSize == fileSize
                            && !session.isExpired()
                            && isActive(session)
                    ) {

                        session.touch();

                        return buildInitResponse(
                                session,
                                true
                        );
                    }
                }
            }

            /* ==================================
               SESSION LIMITS
               ================================== */

            long activeUserSessions = 0;

            for (UploadSession session : sessions.values()) {

                synchronized (session) {

                    if (
                            session.owner.equals(owner)
                            && isActive(session)
                            && !session.isExpired()
                    ) {

                        activeUserSessions++;
                    }
                }
            }

            if (activeUserSessions >= MAX_USER_SESSIONS) {

                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Maximum active upload sessions reached."
                );
            }

            if (sessions.size() >= MAX_GLOBAL_SESSIONS) {

                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Upload engine is busy."
                );
            }

            ensureDiskSpace(fileSize);

            String uploadId =
                    UUID.randomUUID().toString();

            Path directory =
                    uploadRoot.resolve(uploadId);

            Files.createDirectory(directory);

            UploadSession session = new UploadSession(
                    uploadId,
                    owner,
                    fileName,
                    fileSize,
                    sha256,
                    directory
            );

            sessions.put(uploadId, session);

            log.info(
                    "Upload session initialized. "
                            + "Chunks: {}, PDF bytes: {}",
                    session.totalChunks,
                    fileSize
            );

            return buildInitResponse(
                    session,
                    false
            );
        }
    }

    /* ==========================================
       RECEIVE INDIVIDUAL CHUNK
       ========================================== */

    public UploadStatusResponse uploadChunk(
            String uploadId,
            int chunkIndex,
            MultipartFile chunk

    ) throws IOException {

        UploadSession session =
                requireOwnedSession(uploadId);

        synchronized (session) {

            ensureActive(session);

            if (
                    chunkIndex < 0
                    || chunkIndex >= session.totalChunks
            ) {

                throw new IllegalArgumentException(
                        "Invalid chunk index."
                );
            }

            long expectedSize =
                    expectedChunkSize(
                            session,
                            chunkIndex
                    );

            if (
                    chunk == null
                    || chunk.isEmpty()
                    || chunk.getSize() != expectedSize
            ) {

                throw new IllegalArgumentException(
                        "Invalid chunk size."
                );
            }

            Path destination =
                    chunkPath(session, chunkIndex);

            Path temporaryFile =
                    Files.createTempFile(
                            session.directory,
                            "chunk-",
                            ".part"
                    );

            try {

                ensureDiskSpace(expectedSize);

                try (
                        InputStream input =
                                chunk.getInputStream();

                        OutputStream output =
                                new BufferedOutputStream(
                                        Files.newOutputStream(
                                                temporaryFile
                                        ),
                                        BUFFER_SIZE
                                )
                ) {

                    copyExactly(
                            input,
                            output,
                            expectedSize
                    );
                }

                /* ==============================
                   IDEMPOTENT CHUNK RETRY
                   ============================== */

                if (Files.exists(
                        destination,
                        LinkOption.NOFOLLOW_LINKS
                )) {

                    if (
                            !Files.isRegularFile(
                                    destination,
                                    LinkOption.NOFOLLOW_LINKS
                            )

                            || Files.mismatch(
                                    destination,
                                    temporaryFile
                            ) != -1
                    ) {

                        throw new ResponseStatusException(
                                HttpStatus.CONFLICT,
                                "Chunk already exists "
                                        + "with different content."
                        );
                    }

                } else {

                    publishFile(
                            temporaryFile,
                            destination
                    );
                }

                session.status = "UPLOADING";

                session.touch();

                return buildStatusResponse(session);

            } finally {

                Files.deleteIfExists(temporaryFile);
            }
        }
    }

    /* ==========================================
       GET UPLOAD STATUS
       ========================================== */

    public UploadStatusResponse getStatus(
            String uploadId
    ) throws IOException {

        UploadSession session =
                requireOwnedSession(uploadId);

        synchronized (session) {

            ensureNotExpired(session);

            return buildStatusResponse(session);
        }
    }

    /* ==========================================
       FINALIZE DOCUMENT
       ========================================== */

    public UploadCompleteResponse complete(
            String uploadId
    ) throws IOException {

        long startedAt = System.nanoTime();

        UploadSession session =
                requireOwnedSession(uploadId);

        synchronized (session) {

            ensureNotExpired(session);

            /* ==================================
               IDEMPOTENT COMPLETION

               If the document is already stored,
               retry any unfinished temporary cleanup.
               ================================== */

            if (session.completedResponse != null) {

                cleanupSessionFiles(session);

                return session.completedResponse;
            }

            ensureActive(session);

            List<Integer> uploaded =
                    getUploadedChunks(session);

            if (uploaded.size() != session.totalChunks) {

                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Upload has missing chunks."
                );
            }

            /*
             * Assembly and permanent storage may
             * temporarily require two additional
             * full-file copies.
             */

            ensureDiskSpace(session.fileSize * 2);

            Path assembledFile =
                    session.directory.resolve(
                            "assembled.pdf.part"
                    );

            try {

                session.status = "ASSEMBLING";

                session.touch();

                /* ==============================
                   STREAMING FILE ASSEMBLY
                   ============================== */

                try (
                        OutputStream output =
                                new BufferedOutputStream(
                                        Files.newOutputStream(
                                                assembledFile
                                        ),
                                        BUFFER_SIZE
                                )
                ) {

                    for (
                            int index = 0;
                            index < session.totalChunks;
                            index++
                    ) {

                        Path chunk =
                                chunkPath(session, index);

                        try (
                                InputStream input =
                                        Files.newInputStream(
                                                chunk,
                                                LinkOption.NOFOLLOW_LINKS
                                        )
                        ) {

                            copyExactly(
                                    input,
                                    output,
                                    expectedChunkSize(
                                            session,
                                            index
                                    )
                            );
                        }
                    }
                }

                /* ==============================
                   VERIFY COMPLETE DOCUMENT
                   ============================== */

                session.status = "VERIFYING";

                FileValidationService.ValidatedPdf metadata =
                        validationService
                                .validateAndFingerprint(
                                        assembledFile
                                );

                if (
                        metadata.sizeBytes()
                                != session.fileSize

                        || !metadata.sha256()
                                .equals(session.sha256)
                ) {

                    session.status = "FAILED";

                    session.touch();

                    throw new ResponseStatusException(
                            HttpStatus.UNPROCESSABLE_ENTITY,

                            "Document integrity verification failed. "
                                    + "Restart the upload."
                    );
                }

                /* ==============================
                   STORE VERIFIED PDF
                   ============================== */

                MultipartFile diskFile =
                        new DiskBackedMultipartFile(
                                assembledFile,
                                session.fileName,
                                session.fileSize
                        );

                DocumentStorageService.StoredDocument stored =
                        storageService.store(diskFile);

                if (!stored.sha256().equals(session.sha256)) {

                    session.status = "FAILED";

                    throw new IOException(
                            "Stored document fingerprint mismatch."
                    );
                }

                /* ==============================
                   MARK DOCUMENT COMPLETED
                   ============================== */

                session.status = "COMPLETED";

                session.touch();

                session.completedResponse =
                        new UploadCompleteResponse(
                                session.uploadId,
                                stored.documentId(),
                                session.fileName,
                                stored.sizeBytes(),
                                stored.sha256(),
                                stored.cacheHit(),
                                true,
                                elapsedMillis(startedAt),
                                "COMPLETED",
                                Instant.now(),
                                "Document uploaded and verified."
                        );

                /* ==============================
                   RETRY-AWARE TEMPORARY CLEANUP
                   ============================== */

                cleanupSessionFiles(session);

                log.info(
                        "Chunked upload completed. "
                                + "PDF bytes: {}, Duration: {} ms",

                        stored.sizeBytes(),
                        elapsedMillis(startedAt)
                );

                return session.completedResponse;

            } catch (IOException | RuntimeException exception) {

                if (
                        !"FAILED".equals(session.status)
                        && !"COMPLETED".equals(session.status)
                ) {

                    session.status = "UPLOADING";

                    session.touch();
                }

                throw exception;

            } finally {

                try {

                    Files.deleteIfExists(assembledFile);

                } catch (IOException cleanupError) {

                    log.warn(
                            "Assembled file cleanup failed. "
                                    + "Upload ID: {}",

                            session.uploadId,
                            cleanupError
                    );
                }
            }
        }
    }

    /* ==========================================
       CANCEL UPLOAD
       ========================================== */

    public void cancel(
            String uploadId
    ) throws IOException {

        UploadSession session =
                requireOwnedSession(uploadId);

        synchronized (session) {

            if ("COMPLETED".equals(session.status)) {

                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Completed uploads cannot be cancelled."
                );
            }

            session.status = "CANCELLED";

            deleteDirectory(session.directory);

            sessions.remove(
                    uploadId,
                    session
            );

            log.info(
                    "Upload session cancelled. "
                            + "Temporary resources removed."
            );
        }
    }

    /* ==========================================
       INITIALIZATION RESPONSE
       ========================================== */

    private UploadInitResponse buildInitResponse(
            UploadSession session,
            boolean resumed

    ) throws IOException {

        return new UploadInitResponse(
                session.uploadId,
                null,
                session.fileName,
                session.fileSize,
                CHUNK_SIZE,
                session.totalChunks,
                getUploadedChunks(session),
                false,
                resumed,
                session.status,
                session.expiresAt,

                resumed
                        ? "Existing upload resumed."
                        : "Upload initialized."
        );
    }

    /* ==========================================
       STATUS RESPONSE
       ========================================== */

    private UploadStatusResponse buildStatusResponse(
            UploadSession session
    ) throws IOException {

        List<Integer> uploaded =
                getUploadedChunks(session);

        List<Integer> missing =
                new ArrayList<>();

        long uploadedBytes = 0;

        for (
                int index = 0;
                index < session.totalChunks;
                index++
        ) {

            if (uploaded.contains(index)) {

                uploadedBytes += expectedChunkSize(
                        session,
                        index
                );

            } else {

                missing.add(index);
            }
        }

        double percentage =
                uploadedBytes * 100.0
                        / session.fileSize;

        return new UploadStatusResponse(
                session.uploadId,

                session.completedResponse == null
                        ? null
                        : session.completedResponse.documentId(),

                session.fileName,
                session.fileSize,
                CHUNK_SIZE,
                session.totalChunks,
                uploaded.size(),
                uploaded,
                missing,
                uploadedBytes,
                percentage,
                session.status,
                session.createdAt,
                session.updatedAt,
                session.expiresAt,
                "Upload status retrieved."
        );
    }

    /* ==========================================
       DISCOVER RECEIVED CHUNKS
       ========================================== */

    private List<Integer> getUploadedChunks(
            UploadSession session
    ) throws IOException {

        List<Integer> uploaded =
                new ArrayList<>();

        for (
                int index = 0;
                index < session.totalChunks;
                index++
        ) {

            if ("COMPLETED".equals(session.status)) {

                uploaded.add(index);

                continue;
            }

            Path path =
                    chunkPath(session, index);

            if (
                    Files.isRegularFile(
                            path,
                            LinkOption.NOFOLLOW_LINKS
                    )

                    && Files.size(path)
                            == expectedChunkSize(
                                    session,
                                    index
                            )
            ) {

                uploaded.add(index);
            }
        }

        return uploaded;
    }

    /* ==========================================
       CHUNK SIZE CALCULATION
       ========================================== */

    private long expectedChunkSize(
            UploadSession session,
            int index
    ) {

        long offset =
                (long) index * CHUNK_SIZE;

        return Math.min(
                CHUNK_SIZE,
                session.fileSize - offset
        );
    }

    private Path chunkPath(
            UploadSession session,
            int index
    ) {

        return session.directory.resolve(
                "chunk-" + index + ".bin"
        );
    }

    /* ==========================================
       STREAMING COPY ENGINE
       ========================================== */

    private void copyExactly(
            InputStream input,
            OutputStream output,
            long expectedSize

    ) throws IOException {

        byte[] buffer =
                new byte[BUFFER_SIZE];

        long copied = 0;

        int bytesRead;

        while ((bytesRead = input.read(buffer)) != -1) {

            if (Thread.currentThread().isInterrupted()) {

                throw new IOException(
                        "Upload interrupted."
                );
            }

            if (bytesRead == 0) {

                continue;
            }

            if (bytesRead > expectedSize - copied) {

                throw new IOException(
                        "Received more bytes than expected."
                );
            }

            output.write(
                    buffer,
                    0,
                    bytesRead
            );

            copied += bytesRead;
        }

        if (copied != expectedSize) {

            throw new IOException(
                    "Incomplete chunk received."
            );
        }
    }

    /* ==========================================
       VALIDATE INITIALIZATION REQUEST
       ========================================== */

    private void validateInitRequest(
            UploadInitRequest request
    ) {

        if (
                request == null

                || request.fileName() == null

                || request.fileName().isBlank()

                || request.fileName().length() > 255

                || request.fileSizeBytes() == null

                || request.fileSizeBytes() < 5

                || request.fileSizeBytes() > MAX_FILE_SIZE

                || request.sha256() == null

                || !request.sha256()
                        .matches("[a-fA-F0-9]{64}")
        ) {

            throw new IllegalArgumentException(
                    "Invalid upload initialization request."
            );
        }
    }

    /* ==========================================
       OWNERSHIP VERIFICATION
       ========================================== */

    private UploadSession requireOwnedSession(
            String uploadId
    ) {

        String owner = currentUser();

        if (uploadId == null || uploadId.isBlank()) {

            throw new IllegalArgumentException(
                    "Upload identifier is required."
            );
        }

        UploadSession session =
                sessions.get(uploadId);

        if (
                session == null
                || !session.owner.equals(owner)
        ) {

            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Upload session not found."
            );
        }

        return session;
    }

    private String currentUser() {

        Authentication authentication =
                SecurityContextHolder.getContext()
                        .getAuthentication();

        if (
                authentication == null

                || !authentication.isAuthenticated()

                || authentication instanceof
                        AnonymousAuthenticationToken

                || authentication.getName() == null

                || authentication.getName().isBlank()
        ) {

            throw new AccessDeniedException(
                    "Authenticated user required."
            );
        }

        return authentication.getName();
    }

    /* ==========================================
       SESSION STATE VALIDATION
       ========================================== */

    private boolean isActive(
            UploadSession session
    ) {

        return "INITIALIZED".equals(session.status)

                || "UPLOADING".equals(session.status)

                || "ASSEMBLING".equals(session.status)

                || "VERIFYING".equals(session.status);
    }

    private void ensureNotExpired(
            UploadSession session
    ) {

        if (session.isExpired()) {

            throw new ResponseStatusException(
                    HttpStatus.GONE,
                    "Upload session expired."
            );
        }
    }

    private void ensureActive(
            UploadSession session
    ) {

        ensureNotExpired(session);

        if (
                !"INITIALIZED".equals(session.status)
                && !"UPLOADING".equals(session.status)
        ) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Upload session is not writable."
            );
        }
    }

    /* ==========================================
       EXPIRED SESSION CLEANUP
       ========================================== */

    public void cleanupExpiredSessions() {

        for (UploadSession session : sessions.values()) {

            synchronized (session) {

                if (!session.isExpired()) {

                    continue;
                }

                try {

                    deleteDirectory(session.directory);

                    sessions.remove(
                            session.uploadId,
                            session
                    );

                    log.debug(
                            "Expired upload session removed. "
                                    + "Upload ID: {}",
                            session.uploadId
                    );

                } catch (IOException exception) {

                    log.warn(
                            "Expired upload cleanup failed. "
                                    + "Upload ID: {}",

                            session.uploadId,
                            exception
                    );
                }
            }
        }
    }

    /* ==========================================
       COMPLETED SESSION CLEANUP
       ========================================== */

    private void cleanupSessionFiles(
            UploadSession session
    ) {

        try {

            deleteDirectory(session.directory);

            log.debug(
                    "Completed upload temporary files removed. "
                            + "Upload ID: {}",

                    session.uploadId
            );

        } catch (IOException exception) {

            /*
             * The permanent document has already
             * been stored and verified.
             *
             * A temporary cleanup failure must not
             * invalidate a successfully stored PDF.
             */

            log.warn(
                    "Completed upload cleanup failed after "
                            + "bounded retries. Upload ID: {}",

                    session.uploadId,
                    exception
            );
        }
    }

    /* ==========================================
       RETRY-AWARE DIRECTORY CLEANUP

       Improvements:
       1. Path boundary validation.
       2. Five bounded deletion attempts.
       3. Exponential retry delay.
       4. Explicit directory removal verification.
       5. Thread interruption preservation.
       ========================================== */

    private void deleteDirectory(
            Path directory
    ) throws IOException {

        Path normalized = directory
                .toAbsolutePath()
                .normalize();

        /* ======================================
           CLEANUP PATH PROTECTION
           ====================================== */

        if (
                normalized.equals(uploadRoot)

                || !normalized.startsWith(uploadRoot)

                || !uploadRoot.equals(
                        normalized.getParent()
                )
        ) {

            throw new IOException(
                    "Unsafe upload cleanup path."
            );
        }

        IOException lastFailure = null;

        /* ======================================
           BOUNDED RETRY LOOP
           ====================================== */

        for (
                int attempt = 1;
                attempt <= CLEANUP_MAX_ATTEMPTS;
                attempt++
        ) {

            if (Thread.currentThread().isInterrupted()) {

                throw new IOException(
                        "Upload cleanup interrupted."
                );
            }

            try {

                deleteDirectoryOnce(normalized);

                /* ==============================
                   VERIFY ACTUAL DIRECTORY REMOVAL
                   ============================== */

                if (!Files.notExists(
                        normalized,
                        LinkOption.NOFOLLOW_LINKS
                )) {

                    throw new IOException(
                            "Upload directory still exists "
                                    + "or its removal could not "
                                    + "be verified."
                    );
                }

                if (attempt > 1) {

                    log.info(
                            "Upload cleanup recovered "
                                    + "on attempt {}.",
                            attempt
                    );
                }

                return;

            } catch (IOException exception) {

                lastFailure = exception;

                if (attempt == CLEANUP_MAX_ATTEMPTS) {

                    break;
                }

                long delay =
                        CLEANUP_INITIAL_DELAY_MS
                                * (1L << (attempt - 1));

                log.debug(
                        "Upload cleanup attempt {} failed. "
                                + "Retrying in {} ms. Type: {}",

                        attempt,
                        delay,
                        exception.getClass().getSimpleName()
                );

                try {

                    Thread.sleep(delay);

                } catch (InterruptedException interrupted) {

                    Thread.currentThread().interrupt();

                    throw new IOException(
                            "Upload cleanup retry interrupted.",
                            interrupted
                    );
                }
            }
        }

        throw new IOException(
                "Unable to remove temporary upload directory "
                        + "after "
                        + CLEANUP_MAX_ATTEMPTS
                        + " attempts.",

                lastFailure
        );
    }

    /* ==========================================
       WINDOWS-COMPATIBLE DIRECTORY DELETION

       Phase 1:
       Discover and collect directory entries.

       Phase 2:
       Close the directory traversal stream.

       Phase 3:
       Delete children before their parent.

       This avoids deleting directory entries
       while the traversal stream remains open.
       ========================================== */

    private void deleteDirectoryOnce(
            Path directory
    ) throws IOException {

        if (Files.notExists(
                directory,
                LinkOption.NOFOLLOW_LINKS
        )) {

            return;
        }

        /* ======================================
           SYMBOLIC LINK PROTECTION

           Delete a symbolic link itself without
           traversing its target directory.
           ====================================== */

        if (Files.isSymbolicLink(directory)) {

            Files.deleteIfExists(directory);

            return;
        }

        List<Path> entries;

        /* ======================================
           PHASE 1: COLLECT DIRECTORY ENTRIES
           ====================================== */

        try (Stream<Path> paths = Files.walk(directory)) {

            entries = paths
                    .sorted(
                            Comparator
                                    .comparingInt(
                                            Path::getNameCount
                                    )
                                    .reversed()
                    )
                    .toList();

        } catch (UncheckedIOException exception) {

            throw exception.getCause();
        }

        /*
         * IMPORTANT:
         *
         * Files.walk() has now been closed.
         * No traversal stream is intentionally
         * kept open during the deletion phase.
         */

        /* ======================================
           PHASE 2: DELETE CHILDREN FIRST
           ====================================== */

        for (Path path : entries) {

            if (Thread.currentThread().isInterrupted()) {

                throw new IOException(
                        "Upload directory deletion interrupted."
                );
            }

            Files.deleteIfExists(path);
        }
    }

    /* ==========================================
       DISK SPACE PROTECTION
       ========================================== */

    private void ensureDiskSpace(
            long requiredBytes
    ) throws IOException {

        long usableSpace =
                Files.getFileStore(uploadRoot)
                        .getUsableSpace();

        if (usableSpace < requiredBytes + Math.max(64L, Math.min(1024L, minFreeSpaceMiB)) * MIB) {

            throw new IOException(
                    "Insufficient upload storage space."
            );
        }
    }

    /* ==========================================
       ATOMIC FILE PUBLICATION
       ========================================== */

    private void publishFile(
            Path source,
            Path destination

    ) throws IOException {

        try {

            Files.move(
                    source,
                    destination,
                    StandardCopyOption.ATOMIC_MOVE
            );

        } catch (AtomicMoveNotSupportedException exception) {

            Files.move(
                    source,
                    destination
            );
        }
    }

    /* ==========================================
       DISK-BACKED MULTIPART ADAPTER

       Prevents loading assembled PDFs into RAM.
       ========================================== */

    private static final class DiskBackedMultipartFile
            implements MultipartFile {

        private final Path path;

        private final String fileName;

        private final long size;

        private DiskBackedMultipartFile(
                Path path,
                String fileName,
                long size
        ) {

            this.path = path;

            this.fileName = fileName;

            this.size = size;
        }

        @Override
        public String getName() {

            return "file";
        }

        @Override
        public String getOriginalFilename() {

            return fileName;
        }

        @Override
        public String getContentType() {

            return "application/pdf";
        }

        @Override
        public boolean isEmpty() {

            return size == 0;
        }

        @Override
        public long getSize() {

            return size;
        }

        @Override
        public byte[] getBytes() throws IOException {

            throw new IOException(
                    "Full byte-array loading is disabled "
                            + "for disk-backed documents."
            );
        }

        @Override
        public InputStream getInputStream()
                throws IOException {

            return Files.newInputStream(
                    path,
                    LinkOption.NOFOLLOW_LINKS
            );
        }

        @Override
        public void transferTo(java.io.File destination)
                throws IOException {

            Files.copy(
                    path,
                    destination.toPath()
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
