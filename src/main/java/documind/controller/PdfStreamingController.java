
package documind.controller;

import com.fasterxml.jackson.databind.ObjectMapper;

import documind.interceptor.AiRequestInterceptor;

import documind.service.AiReliabilityService;
import documind.service.DocumentHistoryService;
import documind.service.FileValidationService;
import documind.service.GeminiStreamingService;
import documind.service.ImageToPdfService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.MediaType;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.PrintWriter;

import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/pdf")
@RequiredArgsConstructor
public class PdfStreamingController {

    private final GeminiStreamingService
            geminiStreamingService;

    private final FileValidationService
            fileValidationService;

    private final ImageToPdfService
            imageToPdfService;

    private final DocumentHistoryService
            documentHistoryService;

    private final ObjectMapper
            objectMapper;

    /* ==========================================
       STREAM PDF ANALYSIS
       ========================================== */

    @PostMapping(

            value = "/analyze/stream",

            consumes =
                    MediaType.MULTIPART_FORM_DATA_VALUE,

            produces =
                    MediaType.TEXT_EVENT_STREAM_VALUE
    )
    public void streamPdfAnalysis(

            @RequestParam("file")
            MultipartFile file,

            @RequestParam(
                    value = "prompt",
                    required = false
            )
            String prompt,

            @RequestParam(
                    value = "pageRange",
                    required = false
            )
            String pageRange,

            HttpServletRequest request,

            HttpServletResponse response

    ) throws IOException {

        long startedAt =
                System.nanoTime();

        /* ======================================
           VALIDATE BEFORE COMMITTING SSE
           ====================================== */

        byte[] originalPdf =
                fileValidationService
                        .validateAndReadPdf(file);

        byte[] targetPdf =
                imageToPdfService.extractPageRange(

                        originalPdf,

                        pageRange
                );

        int pageCount =
                imageToPdfService.getPageCount(
                        targetPdf
                );

        String filename =
                file.getOriginalFilename();

        if (filename == null ||
                filename.isBlank()) {

            filename = "document.pdf";
        }

        /* ======================================
           SSE RESPONSE HEADERS
           ====================================== */

        response.setStatus(200);

        response.setContentType(
                MediaType.TEXT_EVENT_STREAM_VALUE
        );

        response.setCharacterEncoding(
                "UTF-8"
        );

        response.setHeader(

                "Cache-Control",

                "no-cache, no-transform"
        );

        response.setHeader(

                "X-Accel-Buffering",

                "no"
        );

        PrintWriter writer =
                response.getWriter();

        try {

            /* ==================================
               INITIAL METADATA
               ================================== */

            sendEvent(

                    writer,

                    "metadata",

                    Map.of(

                            "pageCount",
                            pageCount,

                            "filename",
                            filename,

                            "status",
                            "generating"
                    )
            );

            /* ==================================
               STREAM GEMINI RESPONSE
               ================================== */

            GeminiStreamingService.StreamingResult result =
                    geminiStreamingService.streamAnalysis(

                            targetPdf,

                            prompt,

                            text -> sendEvent(

                                    writer,

                                    "chunk",

                                    Map.of(
                                            "text",
                                            text
                                    )
                            )
                    );

            setOutcome(

                    request,

                    AiReliabilityService.Outcome.SUCCESS
            );

            /* ==================================
               SAVE HISTORY
               ================================== */

            boolean historySaved = true;

            try {

                documentHistoryService.saveRecord(

                        "PDF_ANALYSIS",

                        filename,

                        pageCount,

                        targetPdf.length,

                        result.modelUsed(),

                        prompt,

                        result.analysis()
                );

            } catch (RuntimeException exception) {

                historySaved = false;

                log.warn(
                        "AI response completed but history could not be saved."
                );
            }

            /* ==================================
               COMPLETE SSE RESPONSE
               ================================== */

            sendEvent(

                    writer,

                    "done",

                    Map.of(

                            "modelUsed",
                            result.modelUsed(),

                            "pageCount",
                            pageCount,

                            "historySaved",
                            historySaved,

                            "elapsedMs",
                            elapsedMillis(startedAt)
                    )
            );

        } catch (Exception exception) {

            /* ==================================
               CLIENT DISCONNECTION
               ================================== */

            if (writer.checkError()) {

                setOutcome(

                        request,

                        AiReliabilityService
                                .Outcome.CANCELLED
                );

                log.info(
                        "Streaming client disconnected."
                );

                return;
            }

            /* ==================================
               CLASSIFY AI FAILURE
               ================================== */

            setOutcome(

                    request,

                    classifyFailure(exception)
            );

            String message =
                    resolveErrorMessage(exception);

            log.warn(

                    "AI streaming failed: {}",

                    exception.getClass()
                            .getSimpleName()
            );

            try {

                sendEvent(

                        writer,

                        "error",

                        Map.of(
                                "message",
                                message
                        )
                );

            } catch (IOException ignored) {

                log.debug(
                        "Unable to deliver SSE error event."
                );
            }

        } finally {

            writer.flush();
        }
    }

    /* ==========================================
       WRITE SSE EVENT
       ========================================== */

    private void sendEvent(

            PrintWriter writer,

            String event,

            Object payload

    ) throws IOException {

        String json =
                objectMapper.writeValueAsString(
                        payload
                );

        writer.write(
                "event: " + event + "\n"
        );

        writer.write(
                "data: " + json + "\n\n"
        );

        writer.flush();

        if (writer.checkError()) {

            throw new IOException(
                    "Streaming connection closed."
            );
        }
    }

    /* ==========================================
       REPORT OUTCOME TO INTERCEPTOR
       ========================================== */

    private void setOutcome(

            HttpServletRequest request,

            AiReliabilityService.Outcome outcome

    ) {

        request.setAttribute(

                AiRequestInterceptor.OUTCOME_ATTRIBUTE,

                outcome
        );
    }

    /* ==========================================
       CLASSIFY UPSTREAM FAILURE
       ========================================== */

    private AiReliabilityService.Outcome classifyFailure(
            Exception exception
    ) {

        if (exception instanceof
                RestClientResponseException restException) {

            int status =
                    restException.getStatusCode()
                            .value();

            if (status == 429) {

                return AiReliabilityService
                        .Outcome.RATE_LIMITED;
            }

            if (status >= 500) {

                return AiReliabilityService
                        .Outcome.UPSTREAM_FAILURE;
            }
        }

        if (exception instanceof
                ResourceAccessException) {

            return AiReliabilityService
                    .Outcome.UPSTREAM_FAILURE;
        }

        return AiReliabilityService
                .Outcome.NEUTRAL;
    }

    /* ==========================================
       SAFE USER-FACING ERROR
       ========================================== */

    private String resolveErrorMessage(
            Exception exception
    ) {

        if (exception instanceof
                RestClientResponseException restException) {

            int status =
                    restException.getStatusCode()
                            .value();

            return switch (status) {

                case 400 ->
                        "AI could not process this document.";

                case 401, 403 ->
                        "AI service configuration is invalid.";

                case 404 ->
                        "AI model or document is unavailable.";

                case 429 ->
                        "AI rate limit reached. Please try again shortly.";

                case 500, 502, 503, 504 ->
                        "AI service is temporarily unavailable.";

                default ->
                        "AI request failed. Please try again.";
            };
        }

        if (exception instanceof
                ResourceAccessException) {

            return "AI connection timed out. Please try again.";
        }

        if (exception instanceof
                IllegalStateException) {

            return "AI response was incomplete. Please try again.";
        }

        return "Unable to complete AI analysis.";
    }

    private long elapsedMillis(
            long startedAt
    ) {

        return (System.nanoTime() - startedAt)
                / 1_000_000;
    }
}
