package documind.controller;

import documind.service.DocumentChatService;

import jakarta.annotation.PreDestroy;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.security.authentication
        .AnonymousAuthenticationToken;

import org.springframework.security.core.Authentication;

import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import org.springframework.stereotype.Controller;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.ResourceAccessException;

import org.springframework.web.server.ResponseStatusException;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;

import java.util.Map;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
@Controller
@RequiredArgsConstructor
@RequestMapping("/api/pdf/documents")
public class DocumentChatController {

    /* ==========================================
       CONFIGURATION
       ========================================== */

    private static final long SSE_TIMEOUT_MS =
            180_000L;

    private static final int MAX_WORKER_THREADS = 6;

    private static final int MAX_QUEUED_REQUESTS = 12;

    private static final int MAX_QUESTION_LENGTH = 4000;

    /* ==========================================
       DEPENDENCIES
       ========================================== */

    private final DocumentChatService documentChatService;

    /* ==========================================
       BOUNDED EXECUTOR
       ========================================== */

    private final AtomicInteger threadCounter =
            new AtomicInteger(0);

    private final ThreadPoolExecutor chatExecutor =
            new ThreadPoolExecutor(

                    MAX_WORKER_THREADS,

                    MAX_WORKER_THREADS,

                    60L,

                    TimeUnit.SECONDS,

                    new ArrayBlockingQueue<>(
                            MAX_QUEUED_REQUESTS
                    ),

                    runnable -> {

                        Thread thread = new Thread(

                                runnable,

                                "document-chat-worker-"
                                        + threadCounter
                                        .incrementAndGet()
                        );

                        thread.setDaemon(false);

                        return thread;
                    },

                    new ThreadPoolExecutor.AbortPolicy()
            );

    /* ==========================================
       CHAT REQUEST DTO
       ========================================== */

    public record DocumentChatRequest(

            String question

    ) {}

    /* ==========================================
       STREAM ERROR DTO
       ========================================== */

    public record StreamError(

            int status,

            String code,

            String message,

            boolean partialResponse

    ) {}

    /* ==========================================
       DOCUMENT CHAT STREAMING ENDPOINT

       POST /api/pdf/documents/{documentId}/chat/stream
       ========================================== */

    @PostMapping(

            value = "/{documentId}/chat/stream",

            consumes = MediaType.APPLICATION_JSON_VALUE,

            produces = MediaType.TEXT_EVENT_STREAM_VALUE
    )
    public ResponseEntity<SseEmitter> streamDocumentChat(

            @PathVariable("documentId")
            String documentId,

            @RequestBody
            DocumentChatRequest request

    ) {

        long requestStartedAt =
                System.nanoTime();

        /* ======================================
           STEP 1: VALIDATE REQUEST
           ====================================== */

        Authentication authentication =
                requireAuthentication();

        validateDocumentId(documentId);

        String question =
                validateQuestion(request);

        /* ======================================
           STEP 2: CAPTURE SECURITY CONTEXT

           Spring Security context is thread-local.
           Worker threads require explicit propagation.
           ====================================== */

        SecurityContext workerSecurityContext =
                SecurityContextHolder.createEmptyContext();

        workerSecurityContext.setAuthentication(
                authentication
        );

        /* ======================================
           STEP 3: CREATE SSE EMITTER
           ====================================== */

        SseEmitter emitter =
                new SseEmitter(SSE_TIMEOUT_MS);

        AtomicBoolean terminated =
                new AtomicBoolean(false);

        AtomicBoolean outputStarted =
                new AtomicBoolean(false);

        /* ======================================
           STEP 4: CREATE CANCELLABLE WORKER TASK
           ====================================== */

        FutureTask<Void> task =
                new FutureTask<>(() -> {

                    SecurityContext previousContext =
                            SecurityContextHolder.getContext();

                    try {

                        SecurityContextHolder.setContext(
                                workerSecurityContext
                        );

                        if (terminated.get()) {

                            return null;
                        }

                        executeStreaming(

                                documentId,

                                question,

                                emitter,

                                terminated,

                                outputStarted,

                                requestStartedAt
                        );

                    } finally {

                        /*
                         * Prevent authentication leakage
                         * between reused worker threads.
                         */

                        SecurityContextHolder.setContext(
                                previousContext
                        );
                    }

                    return null;
                });

        /* ======================================
           STEP 5: REGISTER TIMEOUT CALLBACK
           ====================================== */

        emitter.onTimeout(() -> {

            if (terminated.compareAndSet(false, true)) {

                cancelTask(task);

                log.warn(
                        "Document chat SSE timed out after {} ms.",

                        elapsedMillis(requestStartedAt)
                );

                try {

                    emitter.send(

                            SseEmitter.event()

                                    .name("error")

                                    .data(

                                            new StreamError(

                                                    504,

                                                    "STREAM_TIMEOUT",

                                                    "Document chat timed out. "
                                                            + "Please try again.",

                                                    outputStarted.get()
                                            ),

                                            MediaType.APPLICATION_JSON
                                    )
                    );

                } catch (IOException | RuntimeException ignored) {

                    /*
                     * The connection may already
                     * have been closed by the container.
                     */
                } finally {

                    emitter.complete();
                }
            }
        });

        /* ======================================
           STEP 6: REGISTER ERROR CALLBACK
           ====================================== */

        emitter.onError(error -> {

            if (terminated.compareAndSet(false, true)) {

                cancelTask(task);

                log.debug(

                        "Document chat SSE connection error: {}",

                        error.getClass().getSimpleName()
                );
            }
        });

        /* ======================================
           STEP 7: REGISTER COMPLETION CALLBACK
           ====================================== */

        emitter.onCompletion(() -> {

            if (terminated.compareAndSet(false, true)) {

                cancelTask(task);
            }
        });

        /* ======================================
           STEP 8: SUBMIT BOUNDED WORKER TASK
           ====================================== */

        try {

            chatExecutor.execute(task);

        } catch (RejectedExecutionException exception) {

            terminated.set(true);

            task.cancel(false);

            throw new ResponseStatusException(

                    HttpStatus.TOO_MANY_REQUESTS,

                    "Document chat is busy. "
                            + "Please try again shortly."
            );
        }

        /* ======================================
           STEP 9: RETURN STREAMING RESPONSE
           ====================================== */

        return ResponseEntity.ok()

                .contentType(
                        MediaType.TEXT_EVENT_STREAM
                )

                .cacheControl(
                        CacheControl.noStore()
                )

                .header(
                        "X-Accel-Buffering",
                        "no"
                )

                .body(emitter);
    }

    /* ==========================================
       EXECUTE DOCUMENT CHAT
       ========================================== */

    private void executeStreaming(

            String documentId,

            String question,

            SseEmitter emitter,

            AtomicBoolean terminated,

            AtomicBoolean outputStarted,

            long requestStartedAt

    ) {

        try {

            checkStreamActive(terminated);

            /* ==================================
               CONNECT SERVICE TO SSE EVENTS
               ================================== */

            DocumentChatService.ChatListener listener =
                    new DocumentChatService.ChatListener() {

                        @Override
                        public void onMetadata(

                                DocumentChatService.ChatMetadata
                                        metadata

                        ) throws IOException {

                            checkStreamActive(terminated);

                            sendEvent(

                                    emitter,

                                    "metadata",

                                    metadata
                            );
                        }

                        @Override
                        public void onChunk(

                                String text

                        ) throws IOException {

                            checkStreamActive(terminated);

                            if (text == null || text.isEmpty()) {

                                return;
                            }

                            /*
                             * Mark output before attempting
                             * transmission, conservatively.
                             */

                            outputStarted.set(true);

                            sendEvent(

                                    emitter,

                                    "chunk",

                                    Map.of(
                                            "text",
                                            text
                                    )
                            );
                        }
                    };

            /* ==================================
               EXECUTE RETRIEVAL AND AI STREAMING
               ================================== */

            DocumentChatService.ChatResult result =
                    documentChatService.streamChat(

                            documentId,

                            question,

                            listener
                    );

            checkStreamActive(terminated);

            /* ==================================
               SEND FINAL RESULT
               ================================== */

            if (terminated.compareAndSet(false, true)) {

                try {

                    sendEvent(

                            emitter,

                            "done",

                            result
                    );

                    log.info(

                            "Document chat API completed. "
                                    + "AI invoked: {}, "
                                    + "Selected chunks: {}, "
                                    + "Retrieval: {} ms, "
                                    + "First response: {} ms, "
                                    + "Total API time: {} ms",

                            result.aiInvoked(),

                            result.selectedChunkCount(),

                            result.retrievalTimeMs(),

                            result.firstResponseTimeMs(),

                            elapsedMillis(requestStartedAt)
                    );

                    emitter.complete();

                } catch (IOException | RuntimeException exception) {

                    emitter.completeWithError(exception);
                }
            }

        } catch (IOException exception) {

            handleStreamingFailure(

                    emitter,

                    terminated,

                    outputStarted,

                    exception,

                    requestStartedAt
            );

        } catch (RuntimeException exception) {

            handleStreamingFailure(

                    emitter,

                    terminated,

                    outputStarted,

                    exception,

                    requestStartedAt
            );
        }
    }

    /* ==========================================
       SEND SSE EVENT
       ========================================== */

    private void sendEvent(

            SseEmitter emitter,

            String eventName,

            Object payload

    ) throws IOException {

        emitter.send(

                SseEmitter.event()

                        .name(eventName)

                        .data(

                                payload,

                                MediaType.APPLICATION_JSON
                        )
        );
    }

    /* ==========================================
       HANDLE STREAMING FAILURE
       ========================================== */

    private void handleStreamingFailure(

            SseEmitter emitter,

            AtomicBoolean terminated,

            AtomicBoolean outputStarted,

            Exception exception,

            long requestStartedAt

    ) {

        /*
         * Prevent duplicate terminal events when
         * timeout, cancellation and failure overlap.
         */

        if (!terminated.compareAndSet(false, true)) {

            return;
        }

        if (Thread.currentThread().isInterrupted()) {

            emitter.complete();

            return;
        }

        StreamError error =
                buildSafeError(

                        exception,

                        outputStarted.get()
                );

        log.warn(

                "Document chat failed. "
                        + "Error code: {}, "
                        + "Status: {}, "
                        + "Partial response: {}, "
                        + "Exception: {}, "
                        + "Duration: {} ms",

                error.code(),

                error.status(),

                error.partialResponse(),

                exception.getClass().getSimpleName(),

                elapsedMillis(requestStartedAt)
        );

        try {

            sendEvent(

                    emitter,

                    "error",

                    error
            );

            emitter.complete();

        } catch (IOException | RuntimeException sendException) {

            /*
             * The browser may have disconnected.
             * Do not attempt additional SSE writes.
             */

            emitter.completeWithError(sendException);
        }
    }

    /* ==========================================
       SAFE ERROR MAPPING

       Never expose API keys, raw upstream bodies,
       SQL errors or internal stack traces.
       ========================================== */

    private StreamError buildSafeError(

            Exception exception,

            boolean partialResponse

    ) {

        /* ======================================
           APPLICATION ERRORS
           ====================================== */

        if (exception instanceof ResponseStatusException statusException) {

            int status =
                    statusException.getStatusCode().value();

            return switch (status) {

                case 400 -> new StreamError(

                        400,

                        "INVALID_REQUEST",

                        "Invalid document chat request.",

                        partialResponse
                );

                case 401 -> new StreamError(

                        401,

                        "AUTHENTICATION_REQUIRED",

                        "Please sign in again.",

                        partialResponse
                );

                case 403 -> new StreamError(

                        403,

                        "ACCESS_DENIED",

                        "You cannot access this document.",

                        partialResponse
                );

                case 404 -> new StreamError(

                        404,

                        "DOCUMENT_NOT_FOUND",

                        "The requested document is unavailable.",

                        partialResponse
                );

                case 409 -> new StreamError(

                        409,

                        "DOCUMENT_NOT_READY",

                        "Prepare the document before starting AI chat.",

                        partialResponse
                );

                case 413 -> new StreamError(

                        413,

                        "PAYLOAD_TOO_LARGE",

                        "The document or request exceeds "
                                + "the supported limit.",

                        partialResponse
                );

                case 422 -> new StreamError(

                        422,

                        "DOCUMENT_UNPROCESSABLE",

                        "The document could not be processed.",

                        partialResponse
                );

                case 429 -> new StreamError(

                        429,

                        "CHAT_CAPACITY_EXCEEDED",

                        "Too many active requests. "
                                + "Please try again shortly.",

                        partialResponse
                );

                case 503 -> new StreamError(

                        503,

                        "SERVICE_UNAVAILABLE",

                        "Document chat is temporarily unavailable.",

                        partialResponse
                );

                case 504 -> new StreamError(

                        504,

                        "REQUEST_TIMEOUT",

                        "Document chat timed out.",

                        partialResponse
                );

                default -> new StreamError(

                        500,

                        "DOCUMENT_CHAT_FAILED",

                        "Unable to complete document chat.",

                        partialResponse
                );
            };
        }

        /* ======================================
           GEMINI UPSTREAM ERRORS
           ====================================== */

        if (exception instanceof RestClientResponseException upstream) {

            int status =
                    upstream.getStatusCode().value();

            if (status == 429) {

                return new StreamError(

                        429,

                        "AI_RATE_LIMIT",

                        "AI request limit reached. "
                                + "Please try again later.",

                        partialResponse
                );
            }

            if (status == 503 || status == 504) {

                return new StreamError(

                        status,

                        "AI_TEMPORARILY_UNAVAILABLE",

                        "The AI service is temporarily unavailable.",

                        partialResponse
                );
            }

            return new StreamError(

                    502,

                    "AI_PROVIDER_ERROR",

                    "The AI service could not complete the request.",

                    partialResponse
            );
        }

        /* ======================================
           NETWORK AND CONNECTION ERRORS
           ====================================== */

        if (exception instanceof ResourceAccessException) {

            return new StreamError(

                    502,

                    "AI_CONNECTION_ERROR",

                    "Unable to communicate with the AI service.",

                    partialResponse
            );
        }

        /* ======================================
           INPUT VALIDATION ERRORS
           ====================================== */

        if (exception instanceof IllegalArgumentException) {

            return new StreamError(

                    400,

                    "INVALID_REQUEST",

                    "Invalid document chat request.",

                    partialResponse
            );
        }

        /* ======================================
           GENERIC INTERNAL ERROR
           ====================================== */

        return new StreamError(

                500,

                "DOCUMENT_CHAT_FAILED",

                "Unable to complete document chat. "
                        + "Please try again.",

                partialResponse
        );
    }

    /* ==========================================
       AUTHENTICATION VALIDATION
       ========================================== */

    private Authentication requireAuthentication() {

        Authentication authentication =
                SecurityContextHolder

                        .getContext()

                        .getAuthentication();

        if (authentication == null

                || !authentication.isAuthenticated()

                || authentication
                instanceof AnonymousAuthenticationToken

                || authentication.getName() == null

                || authentication.getName().isBlank()) {

            throw new ResponseStatusException(

                    HttpStatus.UNAUTHORIZED,

                    "Authentication is required."
            );
        }

        return authentication;
    }

    /* ==========================================
       DOCUMENT ID VALIDATION
       ========================================== */

    private void validateDocumentId(

            String documentId

    ) {

        if (documentId == null

                || !documentId.matches(
                        "^[a-f0-9]{64}$"
                )) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Invalid document ID."
            );
        }
    }

    /* ==========================================
       QUESTION VALIDATION
       ========================================== */

    private String validateQuestion(

            DocumentChatRequest request

    ) {

        if (request == null

                || request.question() == null

                || request.question().isBlank()) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "A document question is required."
            );
        }

        if (request.question().length()
                > MAX_QUESTION_LENGTH) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Question exceeds the supported length limit."
            );
        }

        return request.question().strip();
    }

    /* ==========================================
       STREAM CANCELLATION CHECK
       ========================================== */

    private void checkStreamActive(

            AtomicBoolean terminated

    ) throws IOException {

        if (terminated.get()

                || Thread.currentThread().isInterrupted()) {

            throw new IOException(

                    "Document chat stream cancelled."
            );
        }
    }

    /* ==========================================
       CANCEL ACTIVE OR QUEUED TASK
       ========================================== */

    private void cancelTask(

            FutureTask<Void> task

    ) {

        task.cancel(true);

        /*
         * Remove cancelled queued tasks immediately
         * instead of retaining them until execution.
         */

        chatExecutor.remove(task);
    }

    /* ==========================================
       GRACEFUL EXECUTOR SHUTDOWN
       ========================================== */

    @PreDestroy
    public void shutdownExecutor() {

        log.info(
                "Shutting down document chat executor."
        );

        chatExecutor.shutdown();

        try {

            if (!chatExecutor.awaitTermination(

                    5,

                    TimeUnit.SECONDS

            )) {

                cancelQueuedTasks();
            }

        } catch (InterruptedException exception) {

            cancelQueuedTasks();

            Thread.currentThread().interrupt();
        }
    }

    private void cancelQueuedTasks() {

        for (Runnable queuedTask
                : chatExecutor.shutdownNow()) {

            if (queuedTask instanceof Future<?> future) {

                future.cancel(false);
            }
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