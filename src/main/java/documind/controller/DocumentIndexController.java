package documind.controller;

import documind.service.DocumentIndexService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

import java.time.Instant;

import java.util.concurrent.TimeUnit;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/pdf/documents")
public class DocumentIndexController {

    /* ==========================================
       DEPENDENCIES
       ========================================== */

    private final DocumentIndexService
            documentIndexService;

    /* ==========================================
       PREPARATION RESPONSE
       ========================================== */

    public record DocumentPreparationResponse(

            String documentId,

            String status,

            int schemaVersion,

            long fileSizeBytes,

            int totalPages,

            int processedPages,

            int pagesWithText,

            int pagesWithoutText,

            long extractedCharacters,

            long indexedCharacters,

            long totalChunks,

            boolean cacheHit,

            long preparationTimeMs,

            long requestTimeMs,

            Instant completedAt,

            String message

    ) {}

    /* ==========================================
       DOCUMENT STATUS RESPONSE
       ========================================== */

    public record DocumentStatusResponse(

            String documentId,

            String status,

            boolean ready,

            Integer schemaVersion,

            Long fileSizeBytes,

            Integer totalPages,

            Integer processedPages,

            Long totalChunks,

            Long indexedCharacters,

            Long preparationTimeMs,

            Instant completedAt,

            String message

    ) {}

    /* ==========================================
       PREPARE STORED DOCUMENT

       POST /api/pdf/documents/{documentId}/prepare

       No multipart upload required.
       ========================================== */

    @PostMapping(

            value = "/{documentId}/prepare",

            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<DocumentPreparationResponse>
    prepareDocument(

            @PathVariable("documentId")
            String documentId

    ) throws IOException {

        long startedAt =
                System.nanoTime();

        try {

            /* ==================================
               EXECUTE PERSISTENT INDEX PREPARATION

               The service handles:
               - Authentication
               - Document ownership
               - Persistent cache
               - Concurrency protection
               - Transaction management
               - Chunk generation
               - Batch insertion
               ================================== */

            DocumentIndexService.IndexPreparationResult
                    preparationResult =

                    documentIndexService.prepare(

                            documentId,

                            null
                    );

            DocumentIndexService.DocumentIndex index =
                    preparationResult.index();

            /* ==================================
               BUILD RESPONSE
               ================================== */

            DocumentPreparationResponse response =
                    new DocumentPreparationResponse(

                            index.documentId(),

                            index.status().name(),

                            index.schemaVersion(),

                            index.fileSizeBytes(),

                            index.totalPages(),

                            index.processedPages(),

                            index.pagesWithText(),

                            index.pagesWithoutText(),

                            index.extractedCharacters(),

                            index.indexedCharacters(),

                            index.totalChunks(),

                            preparationResult.cacheHit(),

                            index.preparationTimeMs(),

                            elapsedMillis(startedAt),

                            index.completedAt(),

                            preparationResult.message()
                    );

            /* ==================================
               PERFORMANCE LOGGING
               ================================== */

            log.info(

                    "Document preparation API completed. "
                            + "Status: {}, "
                            + "Cache hit: {}, "
                            + "Pages: {}, "
                            + "Chunks: {}, "
                            + "Duration: {} ms",

                    response.status(),

                    response.cacheHit(),

                    response.totalPages(),

                    response.totalChunks(),

                    response.requestTimeMs()
            );

            return ResponseEntity.ok()

                    .cacheControl(
                            CacheControl.noStore()
                    )

                    .body(response);

        } catch (IOException | RuntimeException exception) {

            log.warn(

                    "Document preparation API failed. "
                            + "Exception: {}, "
                            + "Duration: {} ms",

                    exception.getClass()
                            .getSimpleName(),

                    elapsedMillis(startedAt)
            );

            /*
             * Preserve the original exception.
             *
             * GlobalExceptionHandler will generate
             * the appropriate HTTP error response.
             */

            throw exception;
        }
    }

    /* ==========================================
       GET DOCUMENT PREPARATION STATUS

       GET /api/pdf/documents/{documentId}/status
       ========================================== */

    @GetMapping(

            value = "/{documentId}/status",

            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<DocumentStatusResponse>
    getDocumentStatus(

            @PathVariable("documentId")
            String documentId

    ) throws IOException {

        long startedAt =
                System.nanoTime();

        /*
         * isReady() also validates authentication,
         * stored document existence and ownership.
         */

        boolean ready =
                documentIndexService.isReady(
                        documentId
                );

        if (!ready) {

            DocumentStatusResponse response =
                    new DocumentStatusResponse(

                            documentId,

                            "NOT_READY",

                            false,

                            null,

                            null,

                            null,

                            null,

                            null,

                            null,

                            null,

                            null,

                            "No reusable prepared index is available."
                    );

            return ResponseEntity.ok()

                    .cacheControl(
                            CacheControl.noStore()
                    )

                    .body(response);
        }

        /* ======================================
           LOAD READY INDEX METADATA
           ====================================== */

        DocumentIndexService.DocumentIndex index =
                documentIndexService.getReadyIndex(
                        documentId
                );

        DocumentStatusResponse response =
                new DocumentStatusResponse(

                        index.documentId(),

                        index.status().name(),

                        true,

                        index.schemaVersion(),

                        index.fileSizeBytes(),

                        index.totalPages(),

                        index.processedPages(),

                        index.totalChunks(),

                        index.indexedCharacters(),

                        index.preparationTimeMs(),

                        index.completedAt(),

                        "Document is ready for AI chat."
                );

        log.debug(

                "Document status API completed in {} ms.",

                elapsedMillis(startedAt)
        );

        return ResponseEntity.ok()

                .cacheControl(
                        CacheControl.noStore()
                )

                .body(response);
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