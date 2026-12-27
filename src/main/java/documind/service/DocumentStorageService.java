package documind.service;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.BufferedOutputStream;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import java.util.HexFormat;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
public class DocumentStorageService {

    private static final long MIB = 1024L * 1024L;

    @Value("${DOCUMIND_MIN_FREE_SPACE_MIB:512}")
    private long minFreeSpaceMiB = 512L;

    private static final int BUFFER_SIZE = 256 * 1024;

    private final Path storageRoot;

    private final FileValidationService validationService;

    private final Semaphore storageSlots =
            new Semaphore(2, true);

    private final Object publishLock = new Object();

    public DocumentStorageService(

            FileValidationService validationService,

            @Value("${documind.storage.root:./storage/documents}")
            String storageRoot

    ) throws IOException {

        this.validationService = validationService;

        this.storageRoot = Path.of(storageRoot)
                .toAbsolutePath()
                .normalize();

        Files.createDirectories(this.storageRoot);

        if (!Files.isDirectory(
                this.storageRoot,
                LinkOption.NOFOLLOW_LINKS
        )) {

            throw new IOException(
                    "Invalid document storage directory."
            );
        }

        log.info(
                "Document storage initialized. "
                        + "Maximum PDF bytes: {}, "
                        + "Concurrent storage operations: 2",

                validationService.getMaxPdfSizeBytes()
        );
    }

    /* ==========================================
       STORED DOCUMENT METADATA
       ========================================== */

    public record StoredDocument(

            String documentId,

            String fileName,

            long sizeBytes,

            String sha256,

            boolean cacheHit,

            long storageTimeMs

    ) {
    }

    /* ==========================================
       STREAMING DOCUMENT STORAGE
       ========================================== */

    public StoredDocument store(
            MultipartFile file
    ) throws IOException {

        long startedAt = System.nanoTime();

        String owner = currentUserScope();

        validationService.validatePdf(file);

        long expectedSize = file.getSize();

        boolean acquired = false;

        Path temporaryFile = null;

        try {

            acquired = storageSlots.tryAcquire(
                    5,
                    TimeUnit.SECONDS
            );

            if (!acquired) {

                throw new IOException(
                        "Document storage is busy. Try again."
                );
            }

            Path userDirectory =
                    resolveUserDirectory(owner);

            Files.createDirectories(userDirectory);

            if (!Files.isDirectory(
                    userDirectory,
                    LinkOption.NOFOLLOW_LINKS
            )) {

                throw new IOException(
                        "Invalid user storage directory."
                );
            }

            ensureDiskSpace(
                    userDirectory,
                    expectedSize
            );

            temporaryFile = Files.createTempFile(

                    userDirectory,

                    "upload-",

                    ".part"
            );

            MessageDigest digest = createDigest();

            long actualSize = 0;

            byte[] buffer = new byte[BUFFER_SIZE];

            /* ==================================
               COPY AND HASH IN ONE PASS
               ================================== */

            try (

                    InputStream input =
                            file.getInputStream();

                    OutputStream output =
                            new BufferedOutputStream(

                                    Files.newOutputStream(

                                            temporaryFile,

                                            StandardOpenOption.WRITE,

                                            StandardOpenOption
                                                    .TRUNCATE_EXISTING
                                    ),

                                    BUFFER_SIZE
                            )

            ) {

                int bytesRead;

                while (
                        (bytesRead = input.read(buffer)) != -1
                ) {

                    if (
                            Thread.currentThread()
                                    .isInterrupted()
                    ) {

                        throw new IOException(
                                "Document storage interrupted."
                        );
                    }

                    if (bytesRead == 0) {

                        continue;
                    }

                    if (
                            bytesRead
                                    > expectedSize - actualSize

                            || bytesRead
                                    > validationService
                                    .getMaxPdfSizeBytes()
                                    - actualSize
                    ) {

                        throw new IllegalArgumentException(
                                "PDF exceeds the declared "
                                        + "or maximum allowed size."
                        );
                    }

                    output.write(
                            buffer,
                            0,
                            bytesRead
                    );

                    digest.update(
                            buffer,
                            0,
                            bytesRead
                    );

                    actualSize += bytesRead;
                }
            }

            if (actualSize != expectedSize) {

                throw new IOException(
                        "Incomplete PDF upload."
                );
            }

            validationService.validateStoredPdf(
                    temporaryFile
            );

            String fingerprint =
                    HexFormat.of().formatHex(
                            digest.digest()
                    );

            String documentId = fingerprint;

            Path destination =
                    resolveDocumentPath(
                            userDirectory,
                            documentId
                    );

            boolean cacheHit;

            /* ==================================
               ATOMIC DOCUMENT PUBLICATION
               ================================== */

            synchronized (publishLock) {

                if (Files.exists(
                        destination,
                        LinkOption.NOFOLLOW_LINKS
                )) {

                    if (

                            !Files.isRegularFile(
                                    destination,
                                    LinkOption.NOFOLLOW_LINKS
                            )

                            || Files.size(destination)
                                    != actualSize

                    ) {

                        throw new IOException(
                                "Stored document is invalid."
                        );
                    }

                    cacheHit = true;

                } else {

                    publishDocument(
                            temporaryFile,
                            destination
                    );

                    temporaryFile = null;

                    cacheHit = false;
                }
            }

            long duration = elapsedMillis(startedAt);

            log.info(
                    "Document storage completed. "
                            + "Cache hit: {}, "
                            + "PDF bytes: {}, "
                            + "Duration: {} ms",

                    cacheHit,

                    actualSize,

                    duration
            );

            return new StoredDocument(

                    documentId,

                    validationService.sanitizeFileName(
                            file.getOriginalFilename()
                    ),

                    actualSize,

                    fingerprint,

                    cacheHit,

                    duration
            );

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw new IOException(
                    "Document storage interrupted.",
                    exception
            );

        } finally {

            try {

                if (temporaryFile != null) {

                    Files.deleteIfExists(temporaryFile);
                }

            } catch (IOException cleanupError) {

                log.warn(
                        "Temporary document cleanup failed. "
                                + "Exception: {}",

                        cleanupError
                                .getClass()
                                .getSimpleName()
                );

            } finally {

                if (acquired) {

                    storageSlots.release();
                }
            }
        }
    }

    /* ==========================================
       RESOLVE AUTHENTICATED USER DOCUMENT
       ========================================== */

    public Path getDocumentPath(
            String documentId
    ) throws IOException {

        Path userDirectory =
                resolveUserDirectory(
                        currentUserScope()
                );

        if (!Files.isDirectory(
                userDirectory,
                LinkOption.NOFOLLOW_LINKS
        )) {

            throw new IllegalArgumentException(
                    "Document not found."
            );
        }

        Path document = resolveDocumentPath(

                userDirectory,

                documentId
        );

        if (!Files.isRegularFile(
                document,
                LinkOption.NOFOLLOW_LINKS
        )) {

            throw new IllegalArgumentException(
                    "Document not found."
            );
        }

        validationService.validateStoredPdf(document);

        return document;
    }

    /* ==========================================
       DOCUMENT EXISTENCE CHECK
       ========================================== */

    public boolean exists(
            String documentId
    ) {

        Path userDirectory =
                resolveUserDirectory(
                        currentUserScope()
                );

        Path document = resolveDocumentPath(

                userDirectory,

                documentId
        );

        return Files.isDirectory(
                userDirectory,
                LinkOption.NOFOLLOW_LINKS
        ) && Files.isRegularFile(
                document,
                LinkOption.NOFOLLOW_LINKS
        );
    }

    /* ==========================================
       SAFE DOCUMENT PUBLICATION
       ========================================== */

    private void publishDocument(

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
       DISK SPACE PROTECTION
       ========================================== */

    private void ensureDiskSpace(

            Path directory,

            long requiredBytes

    ) throws IOException {

        long usableSpace = Files.getFileStore(directory)
                .getUsableSpace();

        if (
                usableSpace
                        < requiredBytes + Math.max(64L, Math.min(1024L, minFreeSpaceMiB)) * MIB
        ) {

            throw new IOException(
                    "Insufficient document storage space."
            );
        }
    }

    /* ==========================================
       USER-SPECIFIC STORAGE ISOLATION
       ========================================== */

    private Path resolveUserDirectory(
            String owner
    ) {

        String ownerHash = HexFormat.of().formatHex(

                createDigest().digest(

                        owner.getBytes(
                                StandardCharsets.UTF_8
                        )
                )
        );

        return storageRoot.resolve(ownerHash)
                .normalize();
    }

    private Path resolveDocumentPath(

            Path userDirectory,

            String documentId

    ) {

        if (

                documentId == null

                || !documentId.matches("[a-f0-9]{64}")

        ) {

            throw new IllegalArgumentException(
                    "Invalid document identifier."
            );
        }

        Path destination = userDirectory.resolve(

                documentId + ".pdf"

        ).normalize();

        if (!destination.startsWith(userDirectory)) {

            throw new IllegalArgumentException(
                    "Invalid document storage path."
            );
        }

        return destination;
    }

    /* ==========================================
       AUTHENTICATION
       ========================================== */

    private String currentUserScope() {

        Authentication authentication =
                SecurityContextHolder.getContext()
                        .getAuthentication();

        if (

                authentication == null

                || !authentication.isAuthenticated()

                || authentication instanceof
                        AnonymousAuthenticationToken

        ) {

            throw new org.springframework.security
                    .access.AccessDeniedException(
                            "Authenticated user required."
                    );
        }

        String name = authentication.getName();

        if (name == null || name.isBlank()) {

            throw new org.springframework.security
                    .access.AccessDeniedException(
                            "Authenticated user identity required."
                    );
        }

        return name;
    }

    /* ==========================================
       SHA-256 ENGINE
       ========================================== */

    private MessageDigest createDigest() {

        try {

            return MessageDigest.getInstance("SHA-256");

        } catch (NoSuchAlgorithmException exception) {

            throw new IllegalStateException(
                    "SHA-256 unavailable.",
                    exception
            );
        }
    }

    private long elapsedMillis(long startedAt) {

        return TimeUnit.NANOSECONDS.toMillis(

                System.nanoTime() - startedAt
        );
    }
}