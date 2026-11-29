package documind.controller;

import documind.dto.UploadInitRequest;
import documind.dto.UploadInitResponse;
import documind.dto.UploadStatusResponse;
import documind.dto.UploadCompleteResponse;

import documind.service.ChunkedUploadService;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/pdf/uploads")
public class ChunkedUploadController {

    private final ChunkedUploadService uploadService;

    /* ==========================================
       INITIALIZE OR RESUME UPLOAD

       POST /api/pdf/uploads/init
       ========================================== */

    @PostMapping(
            value = "/init",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<UploadInitResponse> initializeUpload(

            @Valid
            @RequestBody
            UploadInitRequest request

    ) throws IOException {

        long startedAt = System.nanoTime();

        log.debug(
                "Upload initialization requested. PDF bytes: {}",
                request.fileSizeBytes()
        );

        UploadInitResponse response =
                uploadService.initialize(request);

        log.info(
                "Upload initialization completed. "
                        + "Status: {}, "
                        + "Cache hit: {}, "
                        + "Resumed: {}, "
                        + "Total chunks: {}, "
                        + "Duration: {} ms",

                response.status(),

                response.cacheHit(),

                response.resumed(),

                response.totalChunks(),

                elapsedMillis(startedAt)
        );

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(response);
    }

    /* ==========================================
       RECEIVE INDIVIDUAL CHUNK

       PUT /api/pdf/uploads/{uploadId}/chunks/{chunkIndex}
       ========================================== */

    @PutMapping(
            value = "/{uploadId}/chunks/{chunkIndex}",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<UploadStatusResponse> uploadChunk(

            @PathVariable("uploadId")
            String uploadId,

            @PathVariable("chunkIndex")
            int chunkIndex,

            @RequestParam("chunk")
            MultipartFile chunk

    ) throws IOException {

        long startedAt = System.nanoTime();

        log.debug(
                "Upload chunk received. "
                        + "Chunk index: {}, "
                        + "Chunk bytes: {}",

                chunkIndex,

                chunk.getSize()
        );

        UploadStatusResponse response =
                uploadService.uploadChunk(

                        uploadId,

                        chunkIndex,

                        chunk
                );

        log.debug(
                "Chunk storage completed. "
                        + "Received chunks: {}/{}, "
                        + "Uploaded bytes: {}, "
                        + "Progress: {}%, "
                        + "Duration: {} ms",

                response.receivedChunks(),

                response.totalChunks(),

                response.uploadedBytes(),

                response.progressPercentage(),

                elapsedMillis(startedAt)
        );

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(response);
    }

    /* ==========================================
       GET UPLOAD STATUS

       GET /api/pdf/uploads/{uploadId}/status
       ========================================== */

    @GetMapping(
            value = "/{uploadId}/status",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<UploadStatusResponse> getUploadStatus(

            @PathVariable("uploadId")
            String uploadId

    ) throws IOException {

        UploadStatusResponse response =
                uploadService.getStatus(uploadId);

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(response);
    }

    /* ==========================================
       COMPLETE AND VERIFY UPLOAD

       POST /api/pdf/uploads/{uploadId}/complete
       ========================================== */

    @PostMapping(
            value = "/{uploadId}/complete",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<UploadCompleteResponse> completeUpload(

            @PathVariable("uploadId")
            String uploadId

    ) throws IOException {

        long startedAt = System.nanoTime();

        log.debug("Upload completion requested.");

        UploadCompleteResponse response =
                uploadService.complete(uploadId);

        log.info(
                "Upload completion successful. "
                        + "PDF bytes: {}, "
                        + "Integrity verified: {}, "
                        + "Cache hit: {}, "
                        + "Duration: {} ms",

                response.fileSizeBytes(),

                response.integrityVerified(),

                response.cacheHit(),

                elapsedMillis(startedAt)
        );

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(response);
    }

    /* ==========================================
       CANCEL UPLOAD

       DELETE /api/pdf/uploads/{uploadId}
       ========================================== */

    @DeleteMapping("/{uploadId}")
    public ResponseEntity<Void> cancelUpload(

            @PathVariable("uploadId")
            String uploadId

    ) throws IOException {

        uploadService.cancel(uploadId);

        log.info("Upload cancellation completed.");

        return ResponseEntity.noContent()

                .cacheControl(CacheControl.noStore())

                .build();
    }

    /* ==========================================
       PERFORMANCE UTILITY
       ========================================== */

    private long elapsedMillis(long startedAt) {

        return TimeUnit.NANOSECONDS.toMillis(

                System.nanoTime() - startedAt
        );
    }
}