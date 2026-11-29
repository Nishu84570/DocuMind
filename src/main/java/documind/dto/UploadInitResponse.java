package documind.dto;

import java.time.Instant;
import java.util.List;

public record UploadInitResponse(

        String uploadId,

        String documentId,

        String fileName,

        long fileSizeBytes,

        int chunkSizeBytes,

        int totalChunks,

        List<Integer> uploadedChunks,

        boolean cacheHit,

        boolean resumed,

        String status,

        Instant expiresAt,

        String message

) {

    public UploadInitResponse {

        uploadedChunks = uploadedChunks == null

                ? List.of()

                : List.copyOf(uploadedChunks);
    }
}