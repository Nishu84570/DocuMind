package documind.interceptor;

import com.fasterxml.jackson.databind.ObjectMapper;

import documind.exception.AiBusyException;
import documind.service.AiReliabilityService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.security.authentication
        .AnonymousAuthenticationToken;

import org.springframework.security.core.Authentication;

import org.springframework.security.core.context
        .SecurityContextHolder;

import org.springframework.stereotype.Component;

import org.springframework.web.servlet.HandlerInterceptor;

import java.time.Instant;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class AiRequestInterceptor
        implements HandlerInterceptor {

    /* ==========================================
       REQUEST ATTRIBUTES
       ========================================== */

    private static final String PERMIT_ATTRIBUTE =
            "documind.ai.requestPermit";

    public static final String OUTCOME_ATTRIBUTE =
            "documind.ai.requestOutcome";

    /* ==========================================
       ENDPOINT IDENTIFIERS
       ========================================== */

    private static final String STREAMING_ENDPOINT =
            "/api/pdf/analyze/stream";

    private static final String PREPARATION_ENDPOINT =
            "/api/pdf/prepare";

    /* ==========================================
       DEPENDENCIES
       ========================================== */

    private final AiReliabilityService
            reliabilityService;

    private final ObjectMapper
            objectMapper;

    /* ==========================================
       BEFORE CONTROLLER EXECUTION
       ========================================== */

    @Override
    public boolean preHandle(

            HttpServletRequest request,

            HttpServletResponse response,

            Object handler

    ) throws Exception {

        /*
         * Do not acquire AI permits for
         * OPTIONS or other non-POST requests.
         */

        if (!"POST".equalsIgnoreCase(
                request.getMethod()
        )) {

            return true;
        }

        /* ======================================
           AUTHENTICATION VALIDATION
           ====================================== */

        Authentication authentication =
                SecurityContextHolder.getContext()
                        .getAuthentication();

        if (authentication == null

                || !authentication.isAuthenticated()

                || authentication instanceof
                        AnonymousAuthenticationToken

                || authentication.getName() == null

                || authentication.getName().isBlank()) {

            response.setStatus(
                    HttpServletResponse.SC_UNAUTHORIZED
            );

            response.setContentType(
                    "application/json"
            );

            response.setCharacterEncoding(
                    "UTF-8"
            );

            response.setHeader(
                    "Cache-Control",
                    "no-store"
            );

            objectMapper.writeValue(

                    response.getWriter(),

                    Map.of(

                            "timestamp",
                            Instant.now().toString(),

                            "error",
                            "UNAUTHORIZED",

                            "message",
                            "Authentication required."
                    )
            );

            return false;
        }

        /* ======================================
           ACQUIRE CONCURRENCY PERMIT
           ====================================== */

        try {

            AiReliabilityService.RequestPermit permit =
                    reliabilityService.acquire(
                            authentication.getName()
                    );

            request.setAttribute(

                    PERMIT_ATTRIBUTE,

                    permit
            );

            log.debug(
                    "AI request admitted. Endpoint: {}",

                    request.getRequestURI()
            );

            return true;

        } catch (AiBusyException exception) {

            /* ==================================
               CONCURRENCY / CIRCUIT REJECTION
               ================================== */

            response.setStatus(
                    exception.getStatus()
            );

            response.setContentType(
                    "application/json"
            );

            response.setCharacterEncoding(
                    "UTF-8"
            );

            response.setHeader(
                    "Cache-Control",
                    "no-store"
            );

            response.setHeader(

                    "Retry-After",

                    String.valueOf(
                            exception.getRetryAfterSeconds()
                    )
            );

            objectMapper.writeValue(

                    response.getWriter(),

                    Map.of(

                            "timestamp",
                            Instant.now().toString(),

                            "error",
                            "AI_BUSY",

                            "message",
                            exception.getMessage(),

                            "retryAfter",
                            exception.getRetryAfterSeconds()
                    )
            );

            log.debug(
                    "AI request rejected. "
                            + "Endpoint: {}, "
                            + "Status: {}, "
                            + "Retry after: {} seconds",

                    request.getRequestURI(),

                    exception.getStatus(),

                    exception.getRetryAfterSeconds()
            );

            return false;
        }
    }

    /* ==========================================
       AFTER CONTROLLER EXECUTION
       ========================================== */

    @Override
    public void afterCompletion(

            HttpServletRequest request,

            HttpServletResponse response,

            Object handler,

            Exception exception

    ) {

        Object attribute =
                request.getAttribute(
                        PERMIT_ATTRIBUTE
                );

        if (!(attribute instanceof
                AiReliabilityService.RequestPermit permit)) {

            return;
        }

        try {

            AiReliabilityService.Outcome outcome =
                    resolveOutcome(

                            request,

                            response,

                            exception
                    );

            permit.complete(outcome);

            log.debug(
                    "AI request completed. "
                            + "Endpoint: {}, "
                            + "HTTP status: {}, "
                            + "Outcome: {}",

                    request.getRequestURI(),

                    response.getStatus(),

                    outcome
            );

        } finally {

            /*
             * Always release global and per-user
             * concurrency permits.
             */

            try {

                permit.close();

            } finally {

                request.removeAttribute(
                        PERMIT_ATTRIBUTE
                );
            }
        }
    }

    /* ==========================================
       CLASSIFY REQUEST OUTCOME
       ========================================== */

    private AiReliabilityService.Outcome resolveOutcome(

            HttpServletRequest request,

            HttpServletResponse response,

            Exception exception

    ) {

        /* ======================================
           STEP 1: EXPLICIT CONTROLLER OUTCOME
           ====================================== */

        Object explicitOutcome =
                request.getAttribute(
                        OUTCOME_ATTRIBUTE
                );

        if (explicitOutcome instanceof
                AiReliabilityService.Outcome outcome) {

            return outcome;
        }

        String requestPath =
                request.getRequestURI();

        /* ======================================
           STEP 2: STREAMING RESPONSE PROTECTION
           ====================================== */

        /*
         * SSE may return HTTP 200 even if an
         * error event was sent after headers.
         *
         * The streaming controller is responsible
         * for publishing its explicit outcome.
         */

        if (requestPath.endsWith(
                STREAMING_ENDPOINT
        )) {

            return AiReliabilityService
                    .Outcome.NEUTRAL;
        }

        int status =
                response.getStatus();

        /* ======================================
           STEP 3: UPSTREAM RATE LIMIT
           ====================================== */

        if (status == 429) {

            return AiReliabilityService
                    .Outcome.RATE_LIMITED;
        }

        /* ======================================
           STEP 4: UPSTREAM FAILURE
           ====================================== */

        if (status == 502

                || status == 503

                || status == 504) {

            return AiReliabilityService
                    .Outcome.UPSTREAM_FAILURE;
        }

        /* ======================================
           STEP 5: PDF PREPARATION OUTCOME
           ====================================== */

        /*
         * Successful PDF preparation does not
         * necessarily prove Gemini generation
         * is working.
         *
         * Preparation may only reuse:
         *
         * - Local extracted text
         * - Cached inspection metadata
         * - Cached Gemini remote file
         *
         * Therefore preparation success must
         * not reset consecutive AI failures
         * or close a recovering circuit.
         */

        if (requestPath.endsWith(
                PREPARATION_ENDPOINT
        )) {

            return AiReliabilityService
                    .Outcome.NEUTRAL;
        }

        /* ======================================
           STEP 6: SUCCESSFUL AI GENERATION
           ====================================== */

        if (exception == null

                && status >= 200

                && status < 300) {

            return AiReliabilityService
                    .Outcome.SUCCESS;
        }

        /* ======================================
           STEP 7: NEUTRAL OUTCOME
           ====================================== */

        return AiReliabilityService
                .Outcome.NEUTRAL;
    }
}