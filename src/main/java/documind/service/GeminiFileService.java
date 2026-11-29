package documind.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;

import java.nio.charset.StandardCharsets;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import java.time.Duration;
import java.time.Instant;

import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import java.util.concurrent.atomic.AtomicLong;

@Slf4j
@Service
public class GeminiFileService {

    /* ==========================================
       CORE CONFIGURATION
       ========================================== */

    private static final String API_ROOT =
            "https://generativelanguage.googleapis.com";

    private static final String MIME_TYPE =
            "application/pdf";

    private static final long MIB = 1024L * 1024L;

    private static final long MAX_PDF_SIZE =
            50L * MIB;

    private static final int MAX_CACHE_ENTRIES = 200;

    private static final int MAX_START_ATTEMPTS = 2;

    private static final long START_TIMEOUT_SECONDS = 15;

    private static final long ACTIVATION_TIMEOUT_SECONDS = 30;

    private static final long STATUS_TIMEOUT_SECONDS = 10;

    private static final long QUEUE_TIMEOUT_SECONDS = 15;

    private static final long POLL_INTERVAL_MS = 1000;

    private static final long WORKFLOW_OVERHEAD_SECONDS =
            QUEUE_TIMEOUT_SECONDS
                    + START_TIMEOUT_SECONDS * MAX_START_ATTEMPTS
                    + ACTIVATION_TIMEOUT_SECONDS
                    + 5;

    private final ObjectMapper objectMapper;

    private final HttpClient httpClient;

    private final String apiKey;

    private final long cacheTtlHours;

    private final long uploadTimeoutSeconds;

    private final long maxAdaptiveUploadTimeoutSeconds;

    private final long overallTimeoutSeconds;

    private final boolean adaptiveTimeoutEnabled;

    /* ==========================================
       CACHE AND SINGLE-FLIGHT ENGINE
       ========================================== */

    private final Map<String, RemotePdf> cache =
            new LinkedHashMap<>(32, 0.75f, true);

    private final ConcurrentHashMap<
            String, CompletableFuture<RemotePdf>>
            activeUploads = new ConcurrentHashMap<>();

    private final Semaphore uploadSlots =
            new Semaphore(3, true);

    /* ==========================================
       PERFORMANCE METRICS
       ========================================== */

    private final AtomicLong cacheHits =
            new AtomicLong();

    private final AtomicLong cacheMisses =
            new AtomicLong();

    private final AtomicLong sharedUploadWaits =
            new AtomicLong();

    private final AtomicLong successfulUploads =
            new AtomicLong();

    private final AtomicLong failedUploads =
            new AtomicLong();

    private final AtomicLong uploadTimeouts =
            new AtomicLong();

    private final AtomicLong initializationRetries =
            new AtomicLong();

    private final AtomicLong uploadedBytes =
            new AtomicLong();

    private final AtomicLong totalSuccessfulUploadTimeMs =
            new AtomicLong();

    private final AtomicLong adaptiveTimeoutApplications =
            new AtomicLong();

    private final AtomicLong binaryUploadTimeouts =
            new AtomicLong();

    private final AtomicLong largestSuccessfulUploadBytes =
            new AtomicLong();

    /* ==========================================
       CONSTRUCTOR
       ========================================== */

    public GeminiFileService(

            ObjectMapper objectMapper,

            @Value("${gemini.api-key}")
            String apiKey,

            @Value("${gemini.files.cache-ttl-hours:24}")
            long cacheTtlHours,

            @Value("${gemini.files.upload-timeout-seconds:90}")
            long uploadTimeoutSeconds,

            @Value("${gemini.files.adaptive-timeout-enabled:true}")
            boolean adaptiveTimeoutEnabled,

            @Value("${gemini.files.max-adaptive-upload-timeout-seconds:150}")
            long maxAdaptiveUploadTimeoutSeconds

    ) {

        this.objectMapper = objectMapper;
        this.apiKey = apiKey;

        this.cacheTtlHours =
                Math.min(47, Math.max(1, cacheTtlHours));

        this.uploadTimeoutSeconds =
                Math.min(150, Math.max(10, uploadTimeoutSeconds));

        this.adaptiveTimeoutEnabled =
                adaptiveTimeoutEnabled;

        this.maxAdaptiveUploadTimeoutSeconds =
                Math.min(
                        150,
                        Math.max(
                                this.uploadTimeoutSeconds,
                                maxAdaptiveUploadTimeoutSeconds
                        )
                );

        this.overallTimeoutSeconds =
                WORKFLOW_OVERHEAD_SECONDS
                        + (
                        adaptiveTimeoutEnabled
                                ? this.maxAdaptiveUploadTimeoutSeconds
                                : this.uploadTimeoutSeconds
                );

        this.httpClient = HttpClient.newBuilder()

                .connectTimeout(Duration.ofSeconds(10))

                .version(HttpClient.Version.HTTP_2)

                .followRedirects(HttpClient.Redirect.NEVER)

                .build();

        log.info(
                "Gemini Files API configured. "
                        + "Adaptive timeout: {}, "
                        + "Base binary timeout: {}s, "
                        + "Maximum adaptive binary timeout: {}s, "
                        + "Maximum preparation budget: {}s, "
                        + "Cache TTL: {}h, "
                        + "Concurrent uploads: 3",

                this.adaptiveTimeoutEnabled,
                this.uploadTimeoutSeconds,
                this.maxAdaptiveUploadTimeoutSeconds,
                this.overallTimeoutSeconds,
                this.cacheTtlHours
        );
    }

    /* ==========================================
       REMOTE PDF RECORD
       ========================================== */

    public record RemotePdf(

            String name,
            String uri,
            String mimeType,
            Instant expiresAt

    ) {

        public boolean isExpired() {

            return !Instant.now().isBefore(expiresAt);
        }

        public Map<String, Object> toGeminiPart() {

            return Map.of(
                    "fileData",
                    Map.of(
                            "mimeType", mimeType,
                            "fileUri", uri
                    )
            );
        }
    }

    /* ==========================================
       UPLOAD STAGES
       ========================================== */

    private enum UploadStage {

        INITIALIZATION,

        BINARY_UPLOAD,

        ACTIVATION
    }

    /* ==========================================
       ADAPTIVE UPLOAD POLICY
       ========================================== */

    private record UploadPolicy(

            long binaryTimeoutSeconds,

            long overallTimeoutSeconds

    ) {
    }

    private UploadPolicy resolveUploadPolicy(long pdfSize) {

        long binaryTimeout = uploadTimeoutSeconds;

        if (adaptiveTimeoutEnabled) {

            long additionalSeconds;

            if (pdfSize <= 5L * MIB) {

                additionalSeconds = 0;

            } else if (pdfSize <= 10L * MIB) {

                additionalSeconds = 30;

            } else if (pdfSize <= 15L * MIB) {

                additionalSeconds = 50;

            } else {

                additionalSeconds = 60;
            }

            binaryTimeout = Math.min(

                    maxAdaptiveUploadTimeoutSeconds,

                    uploadTimeoutSeconds + additionalSeconds
            );
        }

        return new UploadPolicy(

                binaryTimeout,

                WORKFLOW_OVERHEAD_SECONDS + binaryTimeout
        );
    }

    /* ==========================================
       GET OR UPLOAD DOCUMENT
       ========================================== */

    public RemotePdf getOrUpload(
            byte[] pdfBytes
    ) throws IOException {

        validatePdf(pdfBytes);

        long requestStartedAt = System.nanoTime();

        UploadPolicy policy =
                resolveUploadPolicy(pdfBytes.length);

        long deadline =
                requestStartedAt
                        + TimeUnit.SECONDS.toNanos(
                                policy.overallTimeoutSeconds()
                        );

        String userScope = currentUserScope();

        String fingerprint = sha256(pdfBytes);

        String cacheKey = userScope + ":" + fingerprint;

        /* ======================================
           STEP 1: CHECK REMOTE CACHE
           ====================================== */

        RemotePdf existing = findCached(cacheKey);

        if (existing != null) {

            cacheHits.incrementAndGet();

            log.info(
                    "Gemini remote PDF cache HIT. "
                            + "Lookup duration: {} ms",

                    elapsedMillis(requestStartedAt)
            );

            return existing;
        }

        /* ======================================
           STEP 2: SINGLE-FLIGHT REGISTRATION
           ====================================== */

        CompletableFuture<RemotePdf> newFuture =
                new CompletableFuture<>();

        CompletableFuture<RemotePdf> existingFuture =
                activeUploads.putIfAbsent(
                        cacheKey,
                        newFuture
                );

        if (existingFuture != null) {

            sharedUploadWaits.incrementAndGet();

            log.info(
                    "Waiting for existing PDF upload."
            );

            return awaitUpload(
                    existingFuture,
                    deadline
            );
        }

        boolean permitAcquired = false;

        try {

            /* ==================================
               STEP 3: DOUBLE-CHECK CACHE
               ================================== */

            RemotePdf secondCheck =
                    findCached(cacheKey);

            if (secondCheck != null) {

                cacheHits.incrementAndGet();

                newFuture.complete(secondCheck);

                return secondCheck;
            }

            cacheMisses.incrementAndGet();

            /* ==================================
               STEP 4: ACQUIRE UPLOAD SLOT
               ================================== */

            long queueStartedAt =
                    System.nanoTime();

            long queueBudget =
                    Math.min(

                            remainingNanos(deadline),

                            TimeUnit.SECONDS.toNanos(
                                    QUEUE_TIMEOUT_SECONDS
                            )
                    );

            permitAcquired =
                    uploadSlots.tryAcquire(

                            queueBudget,

                            TimeUnit.NANOSECONDS
                    );

            if (!permitAcquired) {

                throw new IOException(
                        "Document upload queue is busy."
                );
            }

            log.debug(
                    "PDF upload slot acquired in {} ms",

                    elapsedMillis(queueStartedAt)
            );

            /* ==================================
               STEP 5: APPLY ADAPTIVE POLICY
               ================================== */

            if (policy.binaryTimeoutSeconds()
                    > uploadTimeoutSeconds) {

                adaptiveTimeoutApplications
                        .incrementAndGet();
            }

            log.info(
                    "PDF upload policy resolved. "
                            + "PDF bytes: {}, "
                            + "Binary timeout: {}s, "
                            + "Overall preparation budget: {}s",

                    pdfBytes.length,

                    policy.binaryTimeoutSeconds(),

                    policy.overallTimeoutSeconds()
            );

            /* ==================================
               STEP 6: UPLOAD DOCUMENT
               ================================== */

            long uploadStartedAt =
                    System.nanoTime();

            log.info(
                    "Gemini remote PDF cache MISS. "
                            + "Uploading {} bytes.",

                    pdfBytes.length
            );

            RemotePdf uploaded = uploadPdf(

                    pdfBytes,

                    fingerprint,

                    policy,

                    deadline
            );

            /* ==================================
               STEP 7: SAVE CACHE
               ================================== */

            saveCached(
                    cacheKey,
                    uploaded
            );

            long duration =
                    elapsedMillis(uploadStartedAt);

            successfulUploads.incrementAndGet();

            uploadedBytes.addAndGet(pdfBytes.length);

            totalSuccessfulUploadTimeMs
                    .addAndGet(duration);

            largestSuccessfulUploadBytes
                    .accumulateAndGet(
                            pdfBytes.length,
                            Math::max
                    );

            /* ==================================
               STEP 8: RELEASE SHARED WAITERS
               ================================== */

            newFuture.complete(uploaded);

            log.info(
                    "Remote PDF upload completed. "
                            + "PDF bytes: {}, "
                            + "Upload workflow duration: {} ms, "
                            + "Total preparation duration: {} ms, "
                            + "Cached files: {}",

                    pdfBytes.length,

                    duration,

                    elapsedMillis(requestStartedAt),

                    getCachedFileCount()
            );

            return uploaded;

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            failedUploads.incrementAndGet();

            IOException failure =
                    new IOException(
                            "Document upload interrupted.",
                            exception
                    );

            newFuture.completeExceptionally(failure);

            throw failure;

        } catch (IOException | RuntimeException exception) {

            failedUploads.incrementAndGet();

            if (exception instanceof HttpTimeoutException) {

                uploadTimeouts.incrementAndGet();
            }

            newFuture.completeExceptionally(exception);

            log.warn(
                    "Remote PDF preparation failed. "
                            + "Exception: {}, "
                            + "Duration: {} ms",

                    exception.getClass().getSimpleName(),

                    elapsedMillis(requestStartedAt)
            );

            throw exception;

        } catch (Error error) {

            newFuture.completeExceptionally(error);

            throw error;

        } finally {

            if (permitAcquired) {

                uploadSlots.release();
            }

            activeUploads.remove(
                    cacheKey,
                    newFuture
            );
        }
    }

    /* ==========================================
       WAIT FOR SHARED UPLOAD
       ========================================== */

    private RemotePdf awaitUpload(

            CompletableFuture<RemotePdf> future,

            long deadline

    ) throws IOException {

        long startedAt = System.nanoTime();

        try {

            RemotePdf result =
                    future.get(

                            remainingNanos(deadline),

                            TimeUnit.NANOSECONDS
                    );

            log.info(
                    "Shared PDF upload completed. "
                            + "Wait duration: {} ms",

                    elapsedMillis(startedAt)
            );

            return result;

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw new IOException(
                    "Waiting for PDF upload was interrupted.",
                    exception
            );

        } catch (TimeoutException exception) {

            HttpTimeoutException timeout =
                    new HttpTimeoutException(
                            "Shared PDF upload timed out."
                    );

            timeout.initCause(exception);

            throw timeout;

        } catch (ExecutionException exception) {

            Throwable cause = exception.getCause();

            if (cause instanceof IOException io) {

                throw io;
            }

            if (cause instanceof RuntimeException runtime) {

                throw runtime;
            }

            if (cause instanceof Error error) {

                throw error;
            }

            throw new IOException(
                    "Unable to upload document.",
                    cause
            );
        }
    }

    /* ==========================================
       COMPLETE UPLOAD WORKFLOW
       ========================================== */

    private RemotePdf uploadPdf(

            byte[] pdfBytes,

            String fingerprint,

            UploadPolicy policy,

            long deadline

    ) throws IOException, InterruptedException {

        URI uploadUri = initializeUpload(

                pdfBytes.length,

                fingerprint,

                deadline
        );

        JsonNode file = uploadBinary(

                uploadUri,

                pdfBytes,

                policy.binaryTimeoutSeconds(),

                deadline
        );

        return waitUntilActive(
                file,
                deadline
        );
    }

    /* ==========================================
       STEP 1: INITIALIZE RESUMABLE UPLOAD
       ========================================== */

    private URI initializeUpload(

            int pdfLength,

            String fingerprint,

            long deadline

    ) throws IOException, InterruptedException {

        String displayName =
                "documind-"
                        + fingerprint.substring(0, 16);

        String metadata =
                objectMapper.writeValueAsString(

                        Map.of(
                                "file",
                                Map.of(
                                        "displayName",
                                        displayName
                                )
                        )
                );

        for (
                int attempt = 1;
                attempt <= MAX_START_ATTEMPTS;
                attempt++
        ) {

            HttpRequest request =
                    HttpRequest.newBuilder()

                            .uri(
                                    URI.create(
                                            API_ROOT
                                                    + "/upload/v1beta/files"
                                    )
                            )

                            .timeout(
                                    stageTimeout(
                                            deadline,
                                            START_TIMEOUT_SECONDS
                                    )
                            )

                            .header(
                                    "x-goog-api-key",
                                    apiKey
                            )

                            .header(
                                    "Content-Type",
                                    "application/json"
                            )

                            .header(
                                    "X-Goog-Upload-Protocol",
                                    "resumable"
                            )

                            .header(
                                    "X-Goog-Upload-Command",
                                    "start"
                            )

                            .header(
                                    "X-Goog-Upload-Header-Content-Length",
                                    String.valueOf(pdfLength)
                            )

                            .header(
                                    "X-Goog-Upload-Header-Content-Type",
                                    MIME_TYPE
                            )

                            .POST(
                                    HttpRequest.BodyPublishers
                                            .ofString(metadata)
                            )

                            .build();

            try {

                log.info(
                        "Gemini upload initialization. "
                                + "Attempt: {}/{}",

                        attempt,

                        MAX_START_ATTEMPTS
                );

                HttpResponse<String> response =
                        sendRequest(

                                request,

                                UploadStage.INITIALIZATION,

                                deadline
                        );

                requireSuccessful(
                        response.statusCode(),
                        "initialize PDF upload"
                );

                String uploadUrl =
                        response.headers()

                                .firstValue(
                                        "X-Goog-Upload-URL"
                                )

                                .orElseThrow(
                                        () -> new IOException(
                                                "Gemini did not provide "
                                                        + "an upload URL."
                                        )
                                );

                return validateUploadUri(uploadUrl);

            } catch (RestClientResponseException exception) {

                int status =
                        exception.getStatusCode().value();

                if (
                        attempt >= MAX_START_ATTEMPTS
                                || !isRetryableStatus(status)
                ) {

                    throw exception;
                }

                initializationRetries.incrementAndGet();

                log.warn(
                        "Transient upload initialization failure. "
                                + "HTTP: {}. Retrying initialization.",

                        status
                );

                retryDelay(deadline);

            } catch (HttpTimeoutException exception) {

                if (attempt >= MAX_START_ATTEMPTS) {

                    throw exception;
                }

                initializationRetries.incrementAndGet();

                log.warn(
                        "Upload initialization timed out. "
                                + "Retrying initialization."
                );

                retryDelay(deadline);
            }
        }

        throw new IOException(
                "Unable to initialize PDF upload."
        );
    }

    /* ==========================================
       STEP 2: ADAPTIVE BINARY UPLOAD
       ========================================== */

    private JsonNode uploadBinary(

            URI uploadUri,

            byte[] pdfBytes,

            long binaryTimeoutSeconds,

            long deadline

    ) throws IOException, InterruptedException {

        Duration effectiveTimeout =
                stageTimeout(

                        deadline,

                        binaryTimeoutSeconds
                );

        HttpRequest request =
                HttpRequest.newBuilder()

                        .uri(uploadUri)

                        .timeout(effectiveTimeout)

                        .header(
                                "Content-Type",
                                MIME_TYPE
                        )

                        .header(
                                "X-Goog-Upload-Offset",
                                "0"
                        )

                        .header(
                                "X-Goog-Upload-Command",
                                "upload, finalize"
                        )

                        .POST(
                                HttpRequest.BodyPublishers
                                        .ofByteArray(pdfBytes)
                        )

                        .build();

        long startedAt = System.nanoTime();

        log.info(
                "Gemini binary upload started. "
                        + "PDF bytes: {}, "
                        + "Adaptive timeout: {} seconds, "
                        + "Effective timeout: {} ms",

                pdfBytes.length,

                binaryTimeoutSeconds,

                effectiveTimeout.toMillis()
        );

        HttpResponse<String> response;

        try {

            response = sendRequest(

                    request,

                    UploadStage.BINARY_UPLOAD,

                    deadline
            );

        } catch (HttpTimeoutException exception) {

            binaryUploadTimeouts.incrementAndGet();

            log.warn(
                    "Gemini binary upload timed out. "
                            + "PDF bytes: {}, "
                            + "Duration: {} ms, "
                            + "Configured adaptive timeout: {}s. "
                            + "Automatic binary retry disabled "
                            + "because remote finalization "
                            + "status is unknown.",

                    pdfBytes.length,

                    elapsedMillis(startedAt),

                    binaryTimeoutSeconds
            );

            throw exception;
        }

        requireSuccessful(
                response.statusCode(),
                "upload PDF"
        );

        long duration = elapsedMillis(startedAt);

        double throughput =
                duration > 0

                        ? (pdfBytes.length / 1024.0)
                        / (duration / 1000.0)

                        : 0.0;

        log.info(
                "Gemini binary upload completed. "
                        + "Duration: {} ms, "
                        + "Effective throughput: {} KiB/s",

                duration,

                Math.round(throughput * 100.0) / 100.0
        );

        JsonNode root =
                objectMapper.readTree(response.body());

        if (root == null) {

            throw new IOException(
                    "Gemini returned an empty upload response."
            );
        }

        JsonNode file = root.path("file");

        if (!file.isObject()) {

            throw new IOException(
                    "Gemini returned invalid file metadata."
            );
        }

        return file;
    }

    /* ==========================================
       STEP 3: WAIT FOR FILE ACTIVATION
       ========================================== */

    private RemotePdf waitUntilActive(

            JsonNode file,

            long overallDeadline

    ) throws IOException, InterruptedException {

        String name = file.path("name").asText("");

        validateResourceName(name);

        long startedAt = System.nanoTime();

        long activationDeadline =
                Math.min(

                        overallDeadline,

                        startedAt
                                + TimeUnit.SECONDS.toNanos(
                                        ACTIVATION_TIMEOUT_SECONDS
                                )
                );

        JsonNode current = file;

        int pollCount = 0;

        log.info(
                "Gemini file activation started. "
                        + "Initial state: {}",

                current.path("state").asText("UNKNOWN")
        );

        while (true) {

            remainingNanos(activationDeadline);

            String state =
                    current.path("state").asText("");

            if ("ACTIVE".equals(state)) {

                RemotePdf result =
                        parseRemoteFile(current);

                log.info(
                        "Gemini file activation completed. "
                                + "Duration: {} ms, Polls: {}",

                        elapsedMillis(startedAt),

                        pollCount
                );

                return result;
            }

            if ("FAILED".equals(state)) {

                throw new IOException(
                        "Gemini failed to process the PDF."
                );
            }

            if (!"PROCESSING".equals(state)) {

                throw new IOException(
                        "Gemini returned an unknown file state."
                );
            }

            sleepWithinDeadline(

                    POLL_INTERVAL_MS,

                    activationDeadline
            );

            HttpRequest request =
                    HttpRequest.newBuilder()

                            .uri(
                                    URI.create(
                                            API_ROOT
                                                    + "/v1beta/"
                                                    + name
                                    )
                            )

                            .timeout(
                                    stageTimeout(

                                            activationDeadline,

                                            STATUS_TIMEOUT_SECONDS
                                    )
                            )

                            .header(
                                    "x-goog-api-key",
                                    apiKey
                            )

                            .GET()

                            .build();

            pollCount++;

            HttpResponse<String> response;

            try {

                response = sendRequest(

                        request,

                        UploadStage.ACTIVATION,

                        activationDeadline
                );

            } catch (HttpTimeoutException exception) {

                remainingNanos(activationDeadline);

                log.warn(
                        "Gemini activation status check timed out. "
                                + "Continuing within activation deadline."
                );

                continue;
            }

            if (isRetryableStatus(response.statusCode())) {

                log.warn(
                        "Transient activation status failure. "
                                + "HTTP: {}",

                        response.statusCode()
                );

                continue;
            }

            requireSuccessful(

                    response.statusCode(),

                    "check PDF status"
            );

            current =
                    objectMapper.readTree(response.body());

            if (current == null || !current.isObject()) {

                throw new IOException(
                        "Invalid Gemini activation response."
                );
            }

            log.debug(
                    "Gemini file activation poll: {}, State: {}",

                    pollCount,

                    current.path("state").asText("UNKNOWN")
            );
        }
    }

    /* ==========================================
       HTTP REQUEST EXECUTION
       ========================================== */

    private HttpResponse<String> sendRequest(

            HttpRequest request,

            UploadStage stage,

            long deadline

    ) throws IOException, InterruptedException {

        long startedAt = System.nanoTime();

        long timeoutNanos =
                Math.min(

                        remainingNanos(deadline),

                        request.timeout()

                                .orElse(
                                        Duration.ofSeconds(30)
                                )

                                .toNanos()
                );

        CompletableFuture<HttpResponse<String>> future =
                httpClient.sendAsync(

                        request,

                        HttpResponse.BodyHandlers.ofString()
                );

        try {

            HttpResponse<String> response =
                    future.get(

                            Math.min(
                                    timeoutNanos,
                                    remainingNanos(deadline)
                            ),

                            TimeUnit.NANOSECONDS
                    );

            log.info(
                    "Gemini Files API stage completed. "
                            + "Stage: {}, HTTP: {}, Duration: {} ms",

                    stage,

                    response.statusCode(),

                    elapsedMillis(startedAt)
            );

            return response;

        } catch (TimeoutException exception) {

            future.cancel(true);

            log.warn(
                    "Gemini Files API stage timed out. "
                            + "Stage: {}, Duration: {} ms",

                    stage,

                    elapsedMillis(startedAt)
            );

            HttpTimeoutException timeout =
                    new HttpTimeoutException(
                            "Gemini Files API timeout at stage: "
                                    + stage
                    );

            timeout.initCause(exception);

            throw timeout;

        } catch (HttpTimeoutException exception) {

            future.cancel(true);

            throw exception;

        } catch (InterruptedException exception) {

            future.cancel(true);

            throw exception;

        } catch (ExecutionException exception) {

            Throwable cause = exception.getCause();

            log.warn(
                    "Gemini Files API stage failed. "
                            + "Stage: {}, "
                            + "Exception: {}, "
                            + "Duration: {} ms",

                    stage,

                    cause == null
                            ? "Unknown"
                            : cause.getClass().getSimpleName(),

                    elapsedMillis(startedAt)
            );

            if (cause instanceof HttpTimeoutException) {

                HttpTimeoutException timeout =
                        new HttpTimeoutException(
                                "Gemini Files API timeout at stage: "
                                        + stage
                        );

                timeout.initCause(cause);

                throw timeout;
            }

            if (cause instanceof IOException io) {

                throw io;
            }

            if (cause instanceof RuntimeException runtime) {

                throw runtime;
            }

            if (cause instanceof Error error) {

                throw error;
            }

            throw new IOException(
                    "Gemini Files API request failed at stage: "
                            + stage,

                    cause
            );
        }
    }

    /* ==========================================
       DEADLINE MANAGEMENT
       ========================================== */

    private long remainingNanos(
            long deadline
    ) throws HttpTimeoutException {

        long remaining =
                deadline - System.nanoTime();

        if (remaining <= 0) {

            throw new HttpTimeoutException(
                    "Remote PDF preparation deadline exceeded."
            );
        }

        return remaining;
    }

    private Duration stageTimeout(

            long deadline,

            long maximumSeconds

    ) throws HttpTimeoutException {

        return Duration.ofNanos(

                Math.min(

                        remainingNanos(deadline),

                        TimeUnit.SECONDS.toNanos(
                                maximumSeconds
                        )
                )
        );
    }

    private void sleepWithinDeadline(

            long requestedMillis,

            long deadline

    ) throws IOException, InterruptedException {

        long remaining =
                remainingNanos(deadline);

        long sleepNanos =
                Math.min(

                        remaining,

                        TimeUnit.MILLISECONDS.toNanos(
                                requestedMillis
                        )
                );

        TimeUnit.NANOSECONDS.sleep(sleepNanos);

        remainingNanos(deadline);
    }

    private void retryDelay(
            long deadline
    ) throws IOException, InterruptedException {

        long delay =
                500
                        + ThreadLocalRandom.current()
                        .nextLong(250, 751);

        sleepWithinDeadline(
                delay,
                deadline
        );
    }

    private boolean isRetryableStatus(int status) {

        return status == 408
                || status == 500
                || status == 502
                || status == 503
                || status == 504;
    }

    /* ==========================================
       PARSE REMOTE FILE
       ========================================== */

    private RemotePdf parseRemoteFile(
            JsonNode file
    ) throws IOException {

        String name =
                file.path("name").asText("");

        validateResourceName(name);

        String uri =
                file.path("uri").asText("");

        String mimeType =
                file.path("mimeType").asText(MIME_TYPE);

        if (uri.isBlank()) {

            throw new IOException(
                    "Gemini returned an empty file URI."
            );
        }

        validateRemoteFileUri(uri);

        if (!MIME_TYPE.equalsIgnoreCase(mimeType)) {

            throw new IOException(
                    "Gemini returned an unexpected MIME type."
            );
        }

        Instant localExpiry =
                Instant.now().plus(
                        Duration.ofHours(cacheTtlHours)
                );

        String remoteExpiration =
                file.path("expirationTime").asText("");

        if (!remoteExpiration.isBlank()) {

            try {

                Instant remoteExpiry =
                        Instant.parse(remoteExpiration)
                                .minusSeconds(300);

                if (remoteExpiry.isBefore(localExpiry)) {

                    localExpiry = remoteExpiry;
                }

            } catch (RuntimeException exception) {

                throw new IOException(
                        "Invalid remote file expiry.",
                        exception
                );
            }
        }

        if (!localExpiry.isAfter(Instant.now())) {

            throw new IOException(
                    "Uploaded document has expired."
            );
        }

        return new RemotePdf(

                name,

                uri,

                mimeType,

                localExpiry
        );
    }

    /* ==========================================
       CACHE MANAGEMENT
       ========================================== */

    private synchronized RemotePdf findCached(
            String cacheKey
    ) {

        removeExpiredEntries();

        RemotePdf file = cache.get(cacheKey);

        if (file == null || file.isExpired()) {

            cache.remove(cacheKey);

            return null;
        }

        return file;
    }

    private synchronized void saveCached(

            String cacheKey,

            RemotePdf file

    ) {

        removeExpiredEntries();

        cache.put(
                cacheKey,
                file
        );

        while (cache.size() > MAX_CACHE_ENTRIES) {

            String oldest =
                    cache.keySet()
                            .iterator()
                            .next();

            cache.remove(oldest);
        }
    }

    private void removeExpiredEntries() {

        cache.entrySet().removeIf(

                entry -> entry.getValue().isExpired()
        );
    }

    public synchronized void invalidate(
            byte[] pdfBytes
    ) {

        validatePdf(pdfBytes);

        String key =
                currentUserScope()
                        + ":"
                        + sha256(pdfBytes);

        cache.remove(key);

        log.debug(
                "Remote PDF cache entry invalidated."
        );
    }

    public synchronized int getCachedFileCount() {

        removeExpiredEntries();

        return cache.size();
    }

    /* ==========================================
       PERFORMANCE METRICS
       ========================================== */

    public Map<String, Object> getUploadMetrics() {

        long successful = successfulUploads.get();

        long hits = cacheHits.get();

        long misses = cacheMisses.get();

        long totalLookups = hits + misses;

        double hitRate =
                totalLookups == 0

                        ? 0.0

                        : hits * 100.0 / totalLookups;

        double averageUploadTime =
                successful == 0

                        ? 0.0

                        : totalSuccessfulUploadTimeMs.get()
                        / (double) successful;

        Map<String, Object> metrics =
                new LinkedHashMap<>();

        metrics.put(
                "cachedFiles",
                getCachedFileCount()
        );

        metrics.put(
                "cacheHits",
                hits
        );

        metrics.put(
                "cacheMisses",
                misses
        );

        metrics.put(
                "cacheHitRatePercentage",
                Math.round(hitRate * 100.0) / 100.0
        );

        metrics.put(
                "sharedUploadWaits",
                sharedUploadWaits.get()
        );

        metrics.put(
                "successfulUploads",
                successful
        );

        metrics.put(
                "failedUploads",
                failedUploads.get()
        );

        metrics.put(
                "uploadTimeouts",
                uploadTimeouts.get()
        );

        metrics.put(
                "initializationRetries",
                initializationRetries.get()
        );

        metrics.put(
                "uploadedBytes",
                uploadedBytes.get()
        );

        metrics.put(
                "averageSuccessfulUploadTimeMs",
                Math.round(averageUploadTime * 100.0) / 100.0
        );

        metrics.put(
                "activeUploadOperations",
                activeUploads.size()
        );

        metrics.put(
                "availableUploadSlots",
                uploadSlots.availablePermits()
        );

        metrics.put(
                "binaryUploadTimeoutSeconds",
                uploadTimeoutSeconds
        );

        metrics.put(
                "overallPreparationTimeoutSeconds",
                overallTimeoutSeconds
        );

        /* ======================================
           NEW ADAPTIVE METRICS
           ====================================== */

        metrics.put(
                "adaptiveTimeoutEnabled",
                adaptiveTimeoutEnabled
        );

        metrics.put(
                "maxAdaptiveUploadTimeoutSeconds",
                maxAdaptiveUploadTimeoutSeconds
        );

        metrics.put(
                "adaptiveTimeoutApplications",
                adaptiveTimeoutApplications.get()
        );

        metrics.put(
                "binaryUploadTimeouts",
                binaryUploadTimeouts.get()
        );

        metrics.put(
                "largestSuccessfulUploadBytes",
                largestSuccessfulUploadBytes.get()
        );

        metrics.put(
                "smallPdfBinaryTimeoutSeconds",
                resolveUploadPolicy(5L * MIB)
                        .binaryTimeoutSeconds()
        );

        metrics.put(
                "mediumPdfBinaryTimeoutSeconds",
                resolveUploadPolicy(10L * MIB)
                        .binaryTimeoutSeconds()
        );

        metrics.put(
                "largePdfBinaryTimeoutSeconds",
                resolveUploadPolicy(15L * MIB)
                        .binaryTimeoutSeconds()
        );

        metrics.put(
                "extraLargePdfBinaryTimeoutSeconds",
                resolveUploadPolicy(25L * MIB)
                        .binaryTimeoutSeconds()
        );

        return Map.copyOf(metrics);
    }

    /* ==========================================
       USER-SPECIFIC CACHE ISOLATION
       ========================================== */

    private String currentUserScope() {

        Authentication authentication =
                SecurityContextHolder.getContext()
                        .getAuthentication();

        if (
                authentication == null

                        || !authentication.isAuthenticated()

                        || authentication instanceof
                        AnonymousAuthenticationToken
        ) {

            throw new IllegalStateException(
                    "Authenticated user required."
            );
        }

        String name = authentication.getName();

        if (name == null || name.isBlank()) {

            throw new IllegalStateException(
                    "Authenticated user identity required."
            );
        }

        return name;
    }

    /* ==========================================
       DOCUMENT FINGERPRINT
       ========================================== */

    private String sha256(byte[] bytes) {

        try {

            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            return HexFormat.of().formatHex(

                    digest.digest(bytes)
            );

        } catch (NoSuchAlgorithmException exception) {

            throw new IllegalStateException(
                    "SHA-256 unavailable.",
                    exception
            );
        }
    }

    /* ==========================================
       PDF VALIDATION
       ========================================== */

    private void validatePdf(byte[] pdfBytes) {

        if (pdfBytes == null || pdfBytes.length < 5) {

            throw new IllegalArgumentException(
                    "PDF cannot be empty."
            );
        }

        if (pdfBytes.length > MAX_PDF_SIZE) {

            throw new IllegalArgumentException(
                    "PDF exceeds the 50 MB remote file limit."
            );
        }

        if (
                pdfBytes[0] != '%'

                        || pdfBytes[1] != 'P'

                        || pdfBytes[2] != 'D'

                        || pdfBytes[3] != 'F'

                        || pdfBytes[4] != '-'
        ) {

            throw new IllegalArgumentException(
                    "Invalid PDF document."
            );
        }
    }

    /* ==========================================
       UPLOAD URL SECURITY
       ========================================== */

    private URI validateUploadUri(
            String url
    ) throws IOException {

        URI uri;

        try {

            uri = URI.create(url);

        } catch (IllegalArgumentException exception) {

            throw new IOException(
                    "Invalid upload URL."
            );
        }

        if (
                !"https".equalsIgnoreCase(uri.getScheme())

                        || !"generativelanguage.googleapis.com"
                        .equalsIgnoreCase(uri.getHost())

                        || uri.getUserInfo() != null

                        || uri.getFragment() != null

                        || (
                        uri.getPort() != -1
                                && uri.getPort() != 443
                )
        ) {

            throw new IOException(
                    "Untrusted Gemini upload URL."
            );
        }

        return uri;
    }

    private void validateRemoteFileUri(
            String url
    ) throws IOException {

        URI uri = validateUploadUri(url);

        if (
                uri.getPath() == null

                        || !uri.getPath().matches(
                        "/v1beta/files/[a-z0-9-]{1,40}"
                )

                        || uri.getQuery() != null
        ) {

            throw new IOException(
                    "Invalid Gemini remote file URI."
            );
        }
    }

    private void validateResourceName(
            String name
    ) throws IOException {

        if (!name.matches("files/[a-z0-9-]{1,40}")) {

            throw new IOException(
                    "Invalid remote file resource."
            );
        }
    }

    /* ==========================================
       HTTP STATUS VALIDATION
       ========================================== */

    private void requireSuccessful(

            int status,

            String operation

    ) throws IOException {

        if (status >= 200 && status < 300) {

            return;
        }

        log.warn(
                "Gemini Files API failed. "
                        + "Operation: {}, HTTP: {}",

                operation,

                status
        );

        throw new RestClientResponseException(

                "Gemini Files API failed.",

                status,

                "Gemini Files API error",

                null,

                new byte[0],

                StandardCharsets.UTF_8
        );
    }

    /* ==========================================
       TIME UTILITIES
       ========================================== */

    private long elapsedMillis(long start) {

        return (System.nanoTime() - start)
                / 1_000_000;
    }
}