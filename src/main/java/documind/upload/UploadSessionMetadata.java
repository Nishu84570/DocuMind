
package documind.upload;

import documind.config.PdfUploadLimits;

import documind.dto.UploadCompleteResponse;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Persistent representation of a chunked upload session.
 *
 * Stores session identity, ownership, lifecycle state,
 * file metadata and optional completion information.
 *
 * Uploaded chunk progress is reconstructed from disk.
 */
public record UploadSessionMetadata(

        int schemaVersion,

        String uploadId,

        String owner,

        String fileName,

        long fileSizeBytes,

        String sha256,

        int chunkSizeBytes,

        int totalChunks,

        Instant createdAt,

        Instant updatedAt,

        Instant expiresAt,

        String status,

        UploadCompleteResponse completedResponse

) {

    // ==========================================
    // SCHEMA CONFIGURATION
    // ==========================================

    public static final int CURRENT_SCHEMA_VERSION = 1;

    public static final long MAX_FILE_SIZE = PdfUploadLimits.MAX_BYTES;

    public static final int DEFAULT_CHUNK_SIZE =
            8 * 1024 * 1024;

    private static final Pattern SHA256_PATTERN =
            Pattern.compile("^[a-f0-9]{64}$");

    // ==========================================
    // SESSION LIFECYCLE STATES
    // ==========================================

    public enum Status {

        INITIALIZED,

        UPLOADING,

        ASSEMBLING,

        VERIFYING,

        COMPLETED,

        FAILED,

        CANCELLED
    }

    // ==========================================
    // CANONICAL CONSTRUCTOR
    // ==========================================

    public UploadSessionMetadata {

        if (schemaVersion != CURRENT_SCHEMA_VERSION) {

            throw new IllegalArgumentException(
                    "Unsupported upload metadata schema: "
                            + schemaVersion
            );
        }

        uploadId = validateUploadId(uploadId);

        owner = requireText(owner, "owner");

        fileName = requireText(fileName, "fileName");

        if (fileName.length() > 255) {

            throw new IllegalArgumentException(
                    "File name exceeds maximum length."
            );
        }

        if (fileName.contains("/")
                || fileName.contains("\\")
                || fileName.equals(".")
                || fileName.equals("..")
                || fileName.chars().anyMatch(
                        Character::isISOControl
                )) {

            throw new IllegalArgumentException(
                    "Invalid upload file name."
            );
        }

        if (fileSizeBytes < 5
                || fileSizeBytes > MAX_FILE_SIZE) {

            throw new IllegalArgumentException(
                    "Invalid upload file size."
            );
        }

        sha256 = requireText(sha256, "sha256")
                .toLowerCase(Locale.ROOT);

        if (!SHA256_PATTERN.matcher(sha256).matches()) {

            throw new IllegalArgumentException(
                    "Invalid SHA-256 fingerprint."
            );
        }

        if (chunkSizeBytes != DEFAULT_CHUNK_SIZE) {

            throw new IllegalArgumentException(
                    "Unsupported chunk size."
            );
        }

        long expectedChunks =
                (fileSizeBytes + chunkSizeBytes - 1)
                        / chunkSizeBytes;

        if (totalChunks != expectedChunks) {

            throw new IllegalArgumentException(
                    "Invalid total chunk count."
            );
        }

        Objects.requireNonNull(
                createdAt,
                "createdAt is required."
        );

        Objects.requireNonNull(
                updatedAt,
                "updatedAt is required."
        );

        Objects.requireNonNull(
                expiresAt,
                "expiresAt is required."
        );

        if (updatedAt.isBefore(createdAt)) {

            throw new IllegalArgumentException(
                    "Updated timestamp precedes creation."
            );
        }

        if (!expiresAt.isAfter(updatedAt)) {

            throw new IllegalArgumentException(
                    "Expiry must follow update timestamp."
            );
        }

        status = requireText(status, "status")
                .toUpperCase(Locale.ROOT);

        Status parsedStatus;

        try {

            parsedStatus = Status.valueOf(status);

        } catch (IllegalArgumentException exception) {

            throw new IllegalArgumentException(
                    "Invalid upload session status.",
                    exception
            );
        }

        if (parsedStatus == Status.COMPLETED) {

            validateCompletion(
                    completedResponse,
                    uploadId,
                    sha256,
                    fileSizeBytes
            );

        } else if (completedResponse != null) {

            throw new IllegalArgumentException(
                    "Only completed sessions may contain "
                            + "a completion response."
            );
        }
    }

    // ==========================================
    // INITIAL SESSION FACTORY
    // ==========================================

    public static UploadSessionMetadata create(

            String uploadId,

            String owner,

            String fileName,

            long fileSizeBytes,

            String sha256,

            Instant createdAt,

            Instant expiresAt

    ) {

        if (fileSizeBytes < 5
                || fileSizeBytes > MAX_FILE_SIZE) {

            throw new IllegalArgumentException(
                    "Invalid upload file size."
            );
        }

        int totalChunks = Math.toIntExact(

                (fileSizeBytes + DEFAULT_CHUNK_SIZE - 1)
                        / DEFAULT_CHUNK_SIZE
        );

        return new UploadSessionMetadata(

                CURRENT_SCHEMA_VERSION,

                uploadId,

                owner,

                fileName,

                fileSizeBytes,

                sha256,

                DEFAULT_CHUNK_SIZE,

                totalChunks,

                createdAt,

                createdAt,

                expiresAt,

                Status.INITIALIZED.name(),

                null
        );
    }

    // ==========================================
    // IMMUTABLE STATE UPDATE
    // ==========================================

    public UploadSessionMetadata withState(

            Status newStatus,

            Instant newUpdatedAt,

            Instant newExpiresAt,

            UploadCompleteResponse response

    ) {

        Objects.requireNonNull(
                newStatus,
                "New status is required."
        );

        Objects.requireNonNull(
                newUpdatedAt,
                "Updated timestamp is required."
        );

        if (newUpdatedAt.isBefore(updatedAt)) {

            throw new IllegalArgumentException(
                    "Session timestamp cannot move backwards."
            );
        }

        return new UploadSessionMetadata(

                schemaVersion,

                uploadId,

                owner,

                fileName,

                fileSizeBytes,

                sha256,

                chunkSizeBytes,

                totalChunks,

                createdAt,

                newUpdatedAt,

                newExpiresAt,

                newStatus.name(),

                response
        );
    }

    // ==========================================
    // EXPIRATION CHECK
    // ==========================================

    public boolean isExpired(Instant now) {

        Objects.requireNonNull(
                now,
                "Current timestamp is required."
        );

        return !now.isBefore(expiresAt);
    }

    // ==========================================
    // SESSION STATE HELPERS
    // ==========================================

    public boolean isActive() {

        return switch (Status.valueOf(status)) {

            case INITIALIZED,
                 UPLOADING,
                 ASSEMBLING,
                 VERIFYING -> true;

            default -> false;
        };
    }

    public boolean isTerminal() {

        return switch (Status.valueOf(status)) {

            case COMPLETED,
                 FAILED,
                 CANCELLED -> true;

            default -> false;
        };
    }

    public boolean isCompleted() {

        return Status.COMPLETED.name().equals(status);
    }

    public boolean requiresCrashRecovery() {

        return Status.ASSEMBLING.name().equals(status)

                || Status.VERIFYING.name().equals(status);
    }

    // ==========================================
    // EXPECTED CHUNK SIZE
    // ==========================================

    public long expectedChunkSize(int chunkIndex) {

        if (chunkIndex < 0
                || chunkIndex >= totalChunks) {

            throw new IllegalArgumentException(
                    "Invalid chunk index: " + chunkIndex
            );
        }

        long offset =
                (long) chunkIndex * chunkSizeBytes;

        long remaining = fileSizeBytes - offset;

        return Math.min(
                chunkSizeBytes,
                remaining
        );
    }

    // ==========================================
    // UPLOAD ID VALIDATION
    // ==========================================

    private static String validateUploadId(String value) {

        String normalized = requireText(
                value,
                "uploadId"
        );

        try {

            UUID uuid = UUID.fromString(normalized);

            String canonical = uuid.toString();

            if (!canonical.equals(normalized)) {

                throw new IllegalArgumentException(
                        "Upload ID must be a canonical UUID."
                );
            }

            return canonical;

        } catch (IllegalArgumentException exception) {

            throw new IllegalArgumentException(
                    "Invalid upload session ID.",
                    exception
            );
        }
    }

    // ==========================================
    // COMPLETION VALIDATION
    // ==========================================

    private static void validateCompletion(

            UploadCompleteResponse response,

            String uploadId,

            String sha256,

            long fileSizeBytes

    ) {

        if (response == null) {

            throw new IllegalArgumentException(
                    "Completed session requires "
                            + "a completion response."
            );
        }

        if (!uploadId.equals(response.uploadId())

                || !sha256.equals(response.documentId())

                || !sha256.equals(response.sha256())

                || fileSizeBytes != response.fileSizeBytes()

                || !response.integrityVerified()

                || !"COMPLETED".equals(response.status())

                || response.completedAt() == null) {

            throw new IllegalArgumentException(
                    "Completion response does not match "
                            + "session metadata."
            );
        }
    }

    // ==========================================
    // TEXT VALIDATION
    // ==========================================

    private static String requireText(

            String value,

            String fieldName

    ) {

        if (value == null || value.isBlank()) {

            throw new IllegalArgumentException(
                    fieldName + " is required."
            );
        }

        return value;
    }
}
