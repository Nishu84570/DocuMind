package documind.dto;

import java.time.Instant;
import java.util.List;

public record UploadStatusResponse(

        String uploadId,

        String documentId,

        String fileName,

        long fileSizeBytes,

        int chunkSizeBytes,

        int totalChunks,

        int receivedChunks,

        List<Integer> uploadedChunks,

        List<Integer> missingChunks,

        long uploadedBytes,

        double progressPercentage,

        String status,

        Instant createdAt,

        Instant updatedAt,

        Instant expiresAt,

        String message

) {

    public UploadStatusResponse {

        uploadedChunks = uploadedChunks == null

                ? List.of()

                : List.copyOf(uploadedChunks);

        missingChunks = missingChunks == null

                ? List.of()

                : List.copyOf(missingChunks);
    }
}