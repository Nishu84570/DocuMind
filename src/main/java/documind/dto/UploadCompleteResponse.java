package documind.dto;

import java.time.Instant;

public record UploadCompleteResponse(

        String uploadId,

        String documentId,

        String fileName,

        long fileSizeBytes,

        String sha256,

        boolean cacheHit,

        boolean integrityVerified,

        long completionTimeMs,

        String status,

        Instant completedAt,

        String message

) {
}