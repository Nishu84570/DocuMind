package documind.controller;

import documind.dto.PdfPreparationResponse;

import documind.service.FileValidationService;
import documind.service.ImageToPdfService;
import documind.service.PdfPreparationService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.TimeUnit;

@Slf4j
@RestController
@RequestMapping("/api/pdf")
@RequiredArgsConstructor
public class PdfPreparationController {

    /* ==========================================
       DEPENDENCIES
       ========================================== */

    private final PdfPreparationService
            pdfPreparationService;

    private final FileValidationService
            fileValidationService;

    private final ImageToPdfService
            imageToPdfService;

    /* ==========================================
       PDF PREPARATION ENDPOINT
       ========================================== */

    @PostMapping(

            value = "/prepare",

            consumes = MediaType.MULTIPART_FORM_DATA_VALUE,

            produces = MediaType.APPLICATION_JSON_VALUE

    )
    public ResponseEntity<PdfPreparationResponse> preparePdf(

            @RequestParam("file")
            MultipartFile file,

            @RequestParam(
                    value = "purpose",
                    defaultValue = "CHAT"
            )
            String purpose,

            @RequestParam(
                    value = "pageRange",
                    required = false
            )
            String pageRange

    ) throws IOException {

        long startedAt = System.nanoTime();

        log.info(

                "PDF preparation request received. "
                        + "Purpose: {}, "
                        + "File size: {} bytes, "
                        + "Page range supplied: {}",

                purpose,

                file.getSize(),

                pageRange != null
                        && !pageRange.isBlank()
        );

        try {

            /* ==================================
               STEP 1: VALIDATE UPLOADED PDF
               ================================== */

            byte[] originalPdf =
                    fileValidationService
                            .validateAndReadPdf(file);

            /* ==================================
               STEP 2: APPLY OPTIONAL PAGE RANGE
               ================================== */

            byte[] targetPdf = originalPdf;

            if (pageRange != null
                    && !pageRange.isBlank()) {

                targetPdf =
                        imageToPdfService
                                .extractPageRange(

                                        originalPdf,

                                        pageRange
                                );
            }

            log.debug(

                    "PDF preparation input validated. "
                            + "Original bytes: {}, "
                            + "Target bytes: {}",

                    originalPdf.length,

                    targetPdf.length
            );

            /* ==================================
               STEP 3: PREPARE DOCUMENT
               ================================== */

            PdfPreparationResponse response =
                    pdfPreparationService.prepare(

                            targetPdf,

                            file.getOriginalFilename(),

                            purpose
                    );

            /* ==================================
               STEP 4: PERFORMANCE LOGGING
               ================================== */

            long totalDuration =
                    elapsedMillis(startedAt);

            log.info(

                    "PDF preparation request completed. "
                            + "Status: {}, "
                            + "Strategy: {}, "
                            + "Pages: {}, "
                            + "Service duration: {} ms, "
                            + "Controller duration: {} ms",

                    response.status(),

                    response.processingStrategy(),

                    response.pageCount(),

                    response.preparationTimeMs(),

                    totalDuration
            );

            /* ==================================
               STEP 5: RETURN READY RESPONSE
               ================================== */

            return ResponseEntity.ok()

                    .header(
                            "Cache-Control",
                            "no-store"
                    )

                    .body(response);

        } catch (HttpTimeoutException exception) {

            /* ==================================
               UPSTREAM TIMEOUT

               Preserve original exception type.

               GlobalExceptionHandler converts
               HttpTimeoutException to HTTP 504.
               ================================== */

            log.warn(

                    "PDF preparation request timed out. "
                            + "Duration: {} ms",

                    elapsedMillis(startedAt)
            );

            throw exception;

        } catch (IOException exception) {

            /* ==================================
               DOCUMENT PROCESSING FAILURE
               ================================== */

            log.warn(

                    "PDF preparation request failed. "
                            + "Exception: {}, "
                            + "Duration: {} ms",

                    exception.getClass().getSimpleName(),

                    elapsedMillis(startedAt)
            );

            throw exception;

        } catch (RuntimeException exception) {

            /* ==================================
               UNEXPECTED PROCESSING FAILURE
               ================================== */

            log.warn(

                    "PDF preparation processing failed. "
                            + "Exception: {}, "
                            + "Duration: {} ms",

                    exception.getClass().getSimpleName(),

                    elapsedMillis(startedAt)
            );

            throw exception;
        }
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