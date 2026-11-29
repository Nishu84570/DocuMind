
package documind.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpStatus;

import org.springframework.security.authentication
        .AnonymousAuthenticationToken;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context
        .SecurityContextHolder;

import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;

import java.util.List;
import java.util.Objects;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentChatService {

    /* ==========================================
       CONFIGURATION
       ========================================== */

    private static final int MAX_CONCURRENT_CHATS = 6;

    private static final int MAX_USER_CONCURRENT_CHATS = 2;

    private static final int MAX_QUESTION_LENGTH = 4000;

    private static final int MAX_CONTEXT_LENGTH = 24_000;

    private static final String NO_CONTEXT_RESPONSE = """
            I couldn't find sufficiently relevant information
            in the retrieved sections of your PDF.

            Try using more specific keywords, a chapter name,
            or terminology used in the document.

            This does not necessarily mean that the information
            is absent from the complete PDF.
            """;

    /* ==========================================
       DEPENDENCIES
       ========================================== */

    private final DocumentRetrievalService
            documentRetrievalService;

    private final GeminiStreamingService
            geminiStreamingService;

    private final DocumentQueryPlanner
            documentQueryPlanner;

    /* ==========================================
       CONCURRENCY CONTROL
       ========================================== */

    private final Semaphore globalChatSlots =
            new Semaphore(
                    MAX_CONCURRENT_CHATS,
                    true
            );

    private final ConcurrentHashMap<String, Integer>
            activeUserChats =
            new ConcurrentHashMap<>();

    /* ==========================================
       STREAM CALLBACK
       ========================================== */

    public interface ChatListener {

        default void onMetadata(
                ChatMetadata metadata
        ) throws IOException {
        }

        void onChunk(
                String text
        ) throws IOException;
    }

    /* ==========================================
       CHAT METADATA
       ========================================== */

    public record ChatMetadata(

            String documentId,

            String retrievalStrategy,

            int totalDocumentPages,

            long totalDocumentChunks,

            int candidateCount,

            int selectedChunkCount,

            int contextCharacters,

            List<DocumentRetrievalService.SourceReference>
                    sources,

            boolean relevantContextFound,

            long retrievalTimeMs

    ) {}

    /* ==========================================
       FINAL CHAT RESULT
       ========================================== */

    public record ChatResult(

            String documentId,

            String modelUsed,

            String analysis,

            String retrievalStrategy,

            int totalDocumentPages,

            long totalDocumentChunks,

            int selectedChunkCount,

            int contextCharacters,

            List<DocumentRetrievalService.SourceReference>
                    sources,

            boolean relevantContextFound,

            boolean aiInvoked,

            long retrievalTimeMs,

            long firstResponseTimeMs,

            long aiProcessingTimeMs,

            long totalTimeMs

    ) {}

    /* ==========================================
       MAIN DOCUMENT CHAT METHOD
       ========================================== */

    public ChatResult streamChat(

            String documentId,

            String question,

            ChatListener listener

    ) throws IOException {

        long requestStartedAt =
                System.nanoTime();

        Objects.requireNonNull(
                listener,
                "Chat listener is required."
        );

        /* ======================================
           STEP 1: VALIDATE REQUEST
           ====================================== */

        String owner =
                currentAuthenticatedOwner();

        validateDocumentId(documentId);

        String normalizedQuestion =
                validateQuestion(question);

        checkInterrupted();

        /* ======================================
           STEP 2: ACQUIRE CONCURRENCY SLOTS
           ====================================== */

        boolean globalSlotAcquired = false;

        boolean userSlotAcquired = false;

        try {

            globalSlotAcquired =
                    globalChatSlots.tryAcquire(
                            5,
                            TimeUnit.SECONDS
                    );

            if (!globalSlotAcquired) {

                throw new ResponseStatusException(

                        HttpStatus.TOO_MANY_REQUESTS,

                        "Document chat is busy. "
                                + "Please try again."
                );
            }

            acquireUserSlot(owner);

            userSlotAcquired = true;

            checkInterrupted();

            /* ==================================
               STEP 3: EXECUTE DOCUMENT CHAT
               ================================== */

            return executeChat(

                    documentId,

                    normalizedQuestion,

                    listener,

                    requestStartedAt
            );

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw new IOException(

                    "Document chat interrupted.",

                    exception
            );

        } finally {

            /* ==================================
               ALWAYS RELEASE CONCURRENCY SLOTS
               ================================== */

            if (userSlotAcquired) {

                releaseUserSlot(owner);
            }

            if (globalSlotAcquired) {

                globalChatSlots.release();
            }
        }
    }

    /* ==========================================
       INTELLIGENT DOCUMENT RETRIEVAL
       ========================================== */

    private record RetrievalExecution(

            DocumentRetrievalService.RetrievalResult
                    result,

            long retrievalTimeMs

    ) {}

    private RetrievalExecution retrieveIntelligently(

            String documentId,

            String originalQuestion

    ) throws IOException {

        long retrievalStartedAt =
                System.nanoTime();

        checkInterrupted();

        /* ======================================
           STEP 1: ORIGINAL RETRIEVAL

           Ownership and index readiness must be
           validated before invoking query planning.
           ====================================== */

        DocumentRetrievalService.RetrievalResult
                originalResult =

                documentRetrievalService.retrieve(

                        documentId,

                        originalQuestion
                );

        validateRetrievalResult(

                documentId,

                originalResult
        );

        checkInterrupted();

        /* ======================================
           STEP 2: FAST OVERVIEW PATH

           Existing recognized overview requests
           do not need an extra Gemini API call.
           ====================================== */

        if (originalResult.strategy()
                == DocumentRetrievalService
                .RetrievalStrategy.DOCUMENT_OVERVIEW

                && originalResult.relevantContextFound()) {

            log.info(
                    "Document retrieval selected "
                            + "direct overview strategy."
            );

            return new RetrievalExecution(

                    originalResult,

                    elapsedMillis(retrievalStartedAt)
            );
        }

        /* ======================================
           STEP 3: INTELLIGENT QUERY PLANNING
           ====================================== */

        DocumentQueryPlanner.QueryPlan plan =
                documentQueryPlanner.plan(
                        originalQuestion
                );

        checkInterrupted();

        /* ======================================
           STEP 4: VALIDATE QUERY PLAN
           ====================================== */

        if (plan == null

                || !plan.aiAssisted()

                || plan.intent() == null

                || plan.searchQuery() == null

                || plan.searchQuery().isBlank()

                || plan.searchQuery().length()
                > MAX_QUESTION_LENGTH) {

            log.debug(
                    "Using original document retrieval."
            );

            return new RetrievalExecution(

                    originalResult,

                    elapsedMillis(retrievalStartedAt)
            );
        }

        /* ======================================
           STEP 5: RESOLVE RETRIEVAL QUERY
           ====================================== */

        String retrievalQuestion;

        if (plan.intent()
                == DocumentQueryPlanner.Intent.OVERVIEW) {

            /*
             * Canonical internal overview command.
             *
             * This is used only for retrieval.
             * The user's original question remains
             * unchanged during answer generation.
             */

            retrievalQuestion =
                    "summarize this pdf";

        } else {

            retrievalQuestion =
                    plan.searchQuery().strip();
        }

        /* ======================================
           STEP 6: AVOID DUPLICATE RETRIEVAL
           ====================================== */

        if (retrievalQuestion.equals(
                originalQuestion
        )) {

            return new RetrievalExecution(

                    originalResult,

                    elapsedMillis(retrievalStartedAt)
            );
        }

        checkInterrupted();

        /* ======================================
           STEP 7: EXECUTE PLANNED RETRIEVAL
           ====================================== */

        DocumentRetrievalService.RetrievalResult
                plannedResult =

                documentRetrievalService.retrieve(

                        documentId,

                        retrievalQuestion
                );

        validateRetrievalResult(

                documentId,

                plannedResult
        );

        checkInterrupted();

        /* ======================================
           STEP 8: VALIDATE PLANNED STRATEGY
           ====================================== */

        boolean strategyMatchesIntent;

        if (plan.intent()
                == DocumentQueryPlanner.Intent.OVERVIEW) {

            strategyMatchesIntent =

                    plannedResult.strategy()
                            == DocumentRetrievalService
                            .RetrievalStrategy
                            .DOCUMENT_OVERVIEW;

        } else {

            strategyMatchesIntent =

                    plannedResult.strategy()
                            == DocumentRetrievalService
                            .RetrievalStrategy
                            .FULL_TEXT_SEARCH;
        }

        /* ======================================
           STEP 9: SELECT RETRIEVAL RESULT
           ====================================== */

        if (strategyMatchesIntent

                && plannedResult.relevantContextFound()) {

            log.info(

                    "Intelligent retrieval completed. "
                            + "Intent: {}, "
                            + "Strategy: {}, "
                            + "Selected chunks: {}, "
                            + "Duration: {} ms",

                    plan.intent(),

                    plannedResult.strategy(),

                    plannedResult.selectedChunkCount(),

                    elapsedMillis(retrievalStartedAt)
            );

            return new RetrievalExecution(

                    plannedResult,

                    elapsedMillis(retrievalStartedAt)
            );
        }

        /*
         * Preserve original evidence when rewritten
         * retrieval does not produce usable context.
         */

        log.info(
                "Planned retrieval produced no usable "
                        + "context. Preserving original result."
        );

        return new RetrievalExecution(

                originalResult,

                elapsedMillis(retrievalStartedAt)
        );
    }

    /* ==========================================
       DOCUMENT CHAT ORCHESTRATION
       ========================================== */

    private ChatResult executeChat(

            String documentId,

            String question,

            ChatListener listener,

            long requestStartedAt

    ) throws IOException {

        /* ======================================
           STEP 1: INTELLIGENT CONTEXT RETRIEVAL
           ====================================== */

        RetrievalExecution retrievalExecution =
                retrieveIntelligently(

                        documentId,

                        question
                );

        DocumentRetrievalService.RetrievalResult
                retrievalResult =

                retrievalExecution.result();

        long retrievalTimeMs =
                retrievalExecution.retrievalTimeMs();

        checkInterrupted();

        /* ======================================
           STEP 2: VALIDATE RETRIEVAL RESULT
           ====================================== */

        validateRetrievalResult(

                documentId,

                retrievalResult
        );

        /* ======================================
           STEP 3: BUILD STREAM METADATA
           ====================================== */

        ChatMetadata metadata =
                new ChatMetadata(

                        documentId,

                        retrievalResult.strategy().name(),

                        retrievalResult.totalDocumentPages(),

                        retrievalResult.totalDocumentChunks(),

                        retrievalResult.candidateCount(),

                        retrievalResult.selectedChunkCount(),

                        retrievalResult.contextCharacters(),

                        List.copyOf(
                                retrievalResult.sources()
                        ),

                        retrievalResult.relevantContextFound(),

                        retrievalTimeMs
                );

        /* ======================================
           STEP 4: SEND METADATA
           ====================================== */

        listener.onMetadata(metadata);

        checkInterrupted();

        /* ======================================
           STEP 5: HANDLE NO RELEVANT CONTEXT
           ====================================== */

        if (!retrievalResult.relevantContextFound()) {

            return handleNoContext(

                    documentId,

                    retrievalResult,

                    listener,

                    requestStartedAt,

                    retrievalTimeMs
            );
        }

        /* ======================================
           STEP 6: TRACK AI STREAMING PERFORMANCE
           ====================================== */

        long aiStartedAt =
                System.nanoTime();

        AtomicBoolean firstResponseReceived =
                new AtomicBoolean(false);

        AtomicLong firstResponseTimeMs =
                new AtomicLong(-1);

        GeminiStreamingService.StreamListener
                trackedListener = text -> {

            checkInterrupted();

            if (text == null || text.isEmpty()) {

                return;
            }

            if (!text.isBlank()

                    && firstResponseReceived.compareAndSet(

                            false,

                            true
                    )) {

                long firstResponseTime =
                        elapsedMillis(
                                requestStartedAt
                        );

                firstResponseTimeMs.set(
                        firstResponseTime
                );

                log.info(

                        "Document chat first response: {} ms",

                        firstResponseTime
                );
            }

            listener.onChunk(text);
        };

        /* ======================================
           STEP 7: GENERATE AI RESPONSE

           IMPORTANT:

           Always pass the original user question.

           The rewritten query is used exclusively
           for document retrieval.
           ====================================== */

        GeminiStreamingService.StreamingResult
                streamingResult =

                geminiStreamingService.streamRetrievedContext(

                        retrievalResult.context(),

                        question,

                        trackedListener
                );

        checkInterrupted();

        long aiProcessingTime =
                elapsedMillis(aiStartedAt);

        /* ======================================
           STEP 8: VALIDATE AI RESPONSE
           ====================================== */

        validateStreamingResult(
                streamingResult
        );

        /* ======================================
           STEP 9: BUILD FINAL RESULT
           ====================================== */

        ChatResult result =
                new ChatResult(

                        documentId,

                        streamingResult.modelUsed(),

                        streamingResult.analysis(),

                        retrievalResult.strategy().name(),

                        retrievalResult.totalDocumentPages(),

                        retrievalResult.totalDocumentChunks(),

                        retrievalResult.selectedChunkCount(),

                        retrievalResult.contextCharacters(),

                        List.copyOf(
                                retrievalResult.sources()
                        ),

                        true,

                        true,

                        retrievalTimeMs,

                        firstResponseTimeMs.get(),

                        aiProcessingTime,

                        elapsedMillis(
                                requestStartedAt
                        )
                );

        /* ======================================
           STEP 10: PERFORMANCE LOGGING
           ====================================== */

        log.info(

                "Document chat completed. "
                        + "Model: {}, "
                        + "Strategy: {}, "
                        + "Selected chunks: {}, "
                        + "Context characters: {}, "
                        + "Retrieval and planning: {} ms, "
                        + "First response: {} ms, "
                        + "AI processing: {} ms, "
                        + "Total: {} ms",

                result.modelUsed(),

                result.retrievalStrategy(),

                result.selectedChunkCount(),

                result.contextCharacters(),

                result.retrievalTimeMs(),

                result.firstResponseTimeMs(),

                result.aiProcessingTimeMs(),

                result.totalTimeMs()
        );

        return result;
    }

    /* ==========================================
       NO RELEVANT CONTEXT HANDLING
       ========================================== */

    private ChatResult handleNoContext(

            String documentId,

            DocumentRetrievalService.RetrievalResult
                    retrievalResult,

            ChatListener listener,

            long requestStartedAt,

            long retrievalTimeMs

    ) throws IOException {

        checkInterrupted();

        String response =
                NO_CONTEXT_RESPONSE.strip();

        long firstResponseTime =
                elapsedMillis(
                        requestStartedAt
                );

        /*
         * No answer-generation request is made
         * when relevant evidence is unavailable.
         *
         * Query planning may already have invoked
         * Gemini before reaching this stage.
         */

        listener.onChunk(response);

        log.info(

                "Document chat completed without "
                        + "AI answer generation. "
                        + "Reason: No relevant context. "
                        + "Retrieval and planning: {} ms",

                retrievalTimeMs
        );

        return new ChatResult(

                documentId,

                "NONE",

                response,

                retrievalResult.strategy().name(),

                retrievalResult.totalDocumentPages(),

                retrievalResult.totalDocumentChunks(),

                0,

                0,

                List.of(),

                false,

                false,

                retrievalTimeMs,

                firstResponseTime,

                0,

                elapsedMillis(
                        requestStartedAt
                )
        );
    }

    /* ==========================================
       VALIDATE RETRIEVAL RESULT
       ========================================== */

    private void validateRetrievalResult(

            String documentId,

            DocumentRetrievalService.RetrievalResult
                    result

    ) {

        if (result == null) {

            throw new IllegalStateException(

                    "Document retrieval returned no result."
            );
        }

        if (!documentId.equals(result.documentId())) {

            throw new IllegalStateException(

                    "Retrieved document ID mismatch."
            );
        }

        if (result.strategy() == null

                || result.sources() == null

                || result.chunks() == null) {

            throw new IllegalStateException(

                    "Invalid retrieval metadata."
            );
        }

        if (result.totalDocumentPages() <= 0

                || result.totalDocumentChunks() <= 0) {

            throw new IllegalStateException(

                    "Invalid document index metadata."
            );
        }

        if (result.selectedChunkCount()
                != result.chunks().size()) {

            throw new IllegalStateException(

                    "Retrieved chunk count mismatch."
            );
        }

        if (result.context() == null) {

            throw new IllegalStateException(

                    "Retrieved context cannot be null."
            );
        }

        if (result.contextCharacters()
                != result.context().length()) {

            throw new IllegalStateException(

                    "Retrieved context length mismatch."
            );
        }

        if (result.contextCharacters()
                > MAX_CONTEXT_LENGTH) {

            throw new IllegalStateException(

                    "Retrieved context exceeds "
                            + "the supported limit."
            );
        }

        if (result.relevantContextFound()) {

            if (result.context().isBlank()

                    || result.selectedChunkCount() <= 0

                    || result.sources().isEmpty()) {

                throw new IllegalStateException(

                        "Relevant context metadata "
                                + "is inconsistent."
                );
            }

        } else {

            if (!result.context().isBlank()

                    || result.selectedChunkCount() != 0

                    || !result.sources().isEmpty()) {

                throw new IllegalStateException(

                        "Empty context metadata "
                                + "is inconsistent."
                );
            }
        }

        /* ======================================
           VALIDATE SOURCE PAGE REFERENCES
           ====================================== */

        for (

                DocumentRetrievalService.SourceReference
                        source : result.sources()

        ) {

            if (source == null

                    || source.pageNumber() <= 0

                    || source.pageNumber()
                    > result.totalDocumentPages()

                    || source.selectedChunks() <= 0) {

                throw new IllegalStateException(

                        "Invalid retrieved source reference."
                );
            }
        }
    }

    /* ==========================================
       VALIDATE GEMINI STREAMING RESULT
       ========================================== */

    private void validateStreamingResult(

            GeminiStreamingService.StreamingResult
                    result

    ) {

        if (result == null) {

            throw new IllegalStateException(

                    "AI streaming returned no result."
            );
        }

        if (result.modelUsed() == null

                || result.modelUsed().isBlank()) {

            throw new IllegalStateException(

                    "AI model information is missing."
            );
        }

        if (result.analysis() == null

                || result.analysis().isBlank()) {

            throw new IllegalStateException(

                    "AI returned an empty response."
            );
        }
    }

    /* ==========================================
       PER-USER CONCURRENCY CONTROL
       ========================================== */

    private void acquireUserSlot(

            String owner

    ) {

        activeUserChats.compute(

                owner,

                (key, currentCount) -> {

                    int activeCount =

                            currentCount == null

                                    ? 0

                                    : currentCount;

                    if (activeCount
                            >= MAX_USER_CONCURRENT_CHATS) {

                        throw new ResponseStatusException(

                                HttpStatus.TOO_MANY_REQUESTS,

                                "You already have the maximum "
                                        + "number of active "
                                        + "document chats."
                        );
                    }

                    return activeCount + 1;
                }
        );
    }

    /* ==========================================
       RELEASE PER-USER SLOT
       ========================================== */

    private void releaseUserSlot(

            String owner

    ) {

        activeUserChats.computeIfPresent(

                owner,

                (key, currentCount) ->

                        currentCount <= 1

                                ? null

                                : currentCount - 1
        );
    }

    /* ==========================================
       AUTHENTICATION VALIDATION
       ========================================== */

    private String currentAuthenticatedOwner() {

        Authentication authentication =
                SecurityContextHolder

                        .getContext()

                        .getAuthentication();

        if (authentication == null

                || !authentication.isAuthenticated()

                || authentication
                instanceof AnonymousAuthenticationToken) {

            throw new ResponseStatusException(

                    HttpStatus.UNAUTHORIZED,

                    "Authentication is required."
            );
        }

        String owner =
                authentication.getName();

        if (owner == null || owner.isBlank()) {

            throw new ResponseStatusException(

                    HttpStatus.UNAUTHORIZED,

                    "Invalid authenticated user."
            );
        }

        return owner;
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

            String question

    ) {

        if (question == null || question.isBlank()) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "A document question is required."
            );
        }

        if (question.length() > MAX_QUESTION_LENGTH) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Question exceeds the supported "
                            + "length limit."
            );
        }

        return question.strip();
    }

    /* ==========================================
       INTERRUPTION CHECK
       ========================================== */

    private void checkInterrupted()

            throws IOException {

        if (Thread.currentThread().isInterrupted()) {

            throw new IOException(

                    "Document chat cancelled."
            );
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
