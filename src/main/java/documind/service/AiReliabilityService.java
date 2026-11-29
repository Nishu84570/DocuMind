
package documind.service;

import documind.exception.AiBusyException;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.LinkedHashMap;
import java.util.HashMap;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

@Slf4j
@Service
public class AiReliabilityService {

    /* ==========================================
       CONFIGURATION
       ========================================== */

    private final Semaphore globalSlots;

    private final int maxGlobalRequests;

    private final int maxUserRequests;

    private final long acquireTimeoutMs;

    private final int failureThreshold;

    private final long circuitCooldownMs;

    private final long rateLimitCooldownMs;

    /* ==========================================
       USER CONCURRENCY TRACKING
       ========================================== */

    private final Map<String, Integer> userRequests =
            new HashMap<>();

    private final Object userLock = new Object();

    /* ==========================================
       CIRCUIT BREAKER
       ========================================== */

    private final Object circuitLock = new Object();

    private CircuitState circuitState =
            CircuitState.CLOSED;

    private int consecutiveFailures = 0;

    private long circuitOpenedAt = 0;

    private long rateLimitedUntil = 0;

    private long circuitEpoch = 0;

    private boolean probeRunning = false;

    /* ==========================================
       METRICS
       ========================================== */

    private final AtomicLong totalRequests =
            new AtomicLong();

    private final AtomicLong successfulRequests =
            new AtomicLong();

    private final AtomicLong failedRequests =
            new AtomicLong();

    private final AtomicLong rejectedRequests =
            new AtomicLong();

    private final AtomicLong cancelledRequests =
            new AtomicLong();

    private final AtomicLong totalDurationMs =
            new AtomicLong();

    private final AtomicInteger activeRequests =
            new AtomicInteger();

    /* ==========================================
       CONSTRUCTOR
       ========================================== */

    public AiReliabilityService(

            @Value("${documind.ai.max-concurrent:6}")
            int maxGlobalRequests,

            @Value("${documind.ai.max-per-user:3}")
            int maxUserRequests,

            @Value("${documind.ai.acquire-timeout-ms:1000}")
            long acquireTimeoutMs,

            @Value("${documind.ai.failure-threshold:5}")
            int failureThreshold,

            @Value("${documind.ai.circuit-cooldown-ms:30000}")
            long circuitCooldownMs,

            @Value("${documind.ai.rate-limit-cooldown-ms:15000}")
            long rateLimitCooldownMs

    ) {

        this.maxGlobalRequests =
                Math.max(1, maxGlobalRequests);

        this.maxUserRequests =
                Math.min(
                        this.maxGlobalRequests,
                        Math.max(1, maxUserRequests)
                );

        this.acquireTimeoutMs =
                Math.max(0, acquireTimeoutMs);

        this.failureThreshold =
                Math.max(1, failureThreshold);

        this.circuitCooldownMs =
                Math.max(1000, circuitCooldownMs);

        this.rateLimitCooldownMs =
                Math.max(1000, rateLimitCooldownMs);

        this.globalSlots =
                new Semaphore(
                        this.maxGlobalRequests,
                        true
                );

        log.info(
                "AI reliability initialized. Global: {}, Per user: {}",
                this.maxGlobalRequests,
                this.maxUserRequests
        );
    }

    /* ==========================================
       CIRCUIT STATES
       ========================================== */

    public enum CircuitState {

        CLOSED,

        OPEN,

        HALF_OPEN
    }

    public enum Outcome {

        SUCCESS,

        UPSTREAM_FAILURE,

        RATE_LIMITED,

        NEUTRAL,

        CANCELLED
    }

    private record Admission(
            long epoch,
            boolean probe
    ) {}

    /* ==========================================
       ACQUIRE REQUEST PERMIT
       ========================================== */

    public RequestPermit acquire(
            String user
    ) {

        totalRequests.incrementAndGet();

        boolean userReserved = false;

        boolean globalReserved = false;

        boolean admitted = false;

        try {

            checkAvailability();

            reserveUserSlot(user);

            userReserved = true;

            globalReserved =
                    globalSlots.tryAcquire(
                            acquireTimeoutMs,
                            TimeUnit.MILLISECONDS
                    );

            if (!globalReserved) {

                throw new AiBusyException(

                        "AI servers are busy. Please try again shortly.",

                        503,

                        3
                );
            }

            Admission admission =
                    enterCircuit();

            activeRequests.incrementAndGet();

            admitted = true;

            return new RequestPermit(
                    user,
                    admission
            );

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            rejectedRequests.incrementAndGet();

            throw new AiBusyException(

                    "AI request was interrupted.",

                    503,

                    2
            );

        } catch (AiBusyException exception) {

            rejectedRequests.incrementAndGet();

            throw exception;

        } finally {

            if (!admitted) {

                if (globalReserved) {

                    globalSlots.release();
                }

                if (userReserved) {

                    releaseUserSlot(user);
                }
            }
        }
    }

    /* ==========================================
       PER-USER CONCURRENCY LIMIT
       ========================================== */

    private void reserveUserSlot(
            String user
    ) {

        synchronized (userLock) {

            int current =
                    userRequests.getOrDefault(
                            user,
                            0
                    );

            if (current >= maxUserRequests) {

                throw new AiBusyException(

                        "You already have active AI requests. Please wait.",

                        429,

                        3
                );
            }

            userRequests.put(
                    user,
                    current + 1
            );
        }
    }

    private void releaseUserSlot(
            String user
    ) {

        synchronized (userLock) {

            int current =
                    userRequests.getOrDefault(
                            user,
                            0
                    );

            if (current <= 1) {

                userRequests.remove(user);

            } else {

                userRequests.put(
                        user,
                        current - 1
                );
            }
        }
    }

    /* ==========================================
       CHECK CIRCUIT AVAILABILITY
       ========================================== */

    private void checkAvailability() {

        synchronized (circuitLock) {

            checkAvailabilityLocked();
        }
    }

    private void checkAvailabilityLocked() {

        long now =
                System.currentTimeMillis();

        if (now < rateLimitedUntil) {

            throw new AiBusyException(

                    "AI provider rate limit reached. Please retry shortly.",

                    429,

                    secondsRemaining(
                            rateLimitedUntil - now
                    )
            );
        }

        if (circuitState == CircuitState.OPEN) {

            long remaining =
                    circuitCooldownMs -
                    (now - circuitOpenedAt);

            if (remaining > 0) {

                throw new AiBusyException(

                        "AI service is temporarily unavailable.",

                        503,

                        secondsRemaining(remaining)
                );
            }
        }

        if (circuitState == CircuitState.HALF_OPEN &&
                probeRunning) {

            throw new AiBusyException(

                    "AI service is recovering. Please try again shortly.",

                    503,

                    3
            );
        }
    }

    /* ==========================================
       CIRCUIT ADMISSION
       ========================================== */

    private Admission enterCircuit() {

        synchronized (circuitLock) {

            checkAvailabilityLocked();

            if (circuitState == CircuitState.OPEN) {

                circuitState =
                        CircuitState.HALF_OPEN;

                circuitEpoch++;

                probeRunning = false;

                log.info(
                        "AI circuit moved to HALF_OPEN"
                );
            }

            boolean probe =
                    circuitState ==
                    CircuitState.HALF_OPEN;

            if (probe) {

                probeRunning = true;
            }

            return new Admission(
                    circuitEpoch,
                    probe
            );
        }
    }

    /* ==========================================
       RECORD REQUEST OUTCOME
       ========================================== */

    private void recordOutcome(

            Admission admission,

            Outcome outcome

    ) {

        synchronized (circuitLock) {

            if (outcome == Outcome.RATE_LIMITED) {

                rateLimitedUntil =
                        Math.max(

                                rateLimitedUntil,

                                System.currentTimeMillis() +
                                rateLimitCooldownMs
                        );

                log.warn(
                        "AI rate-limit cooldown activated"
                );
            }

            /*
             * Ignore stale circuit results from requests
             * admitted before a circuit state transition.
             */

            if (admission.epoch() != circuitEpoch) {

                return;
            }

            if (admission.probe()) {

                probeRunning = false;

                if (outcome == Outcome.SUCCESS) {

                    closeCircuit();

                } else if (
                        outcome == Outcome.UPSTREAM_FAILURE
                ) {

                    openCircuit();
                }

                /*
                 * Neutral, cancelled and rate-limited
                 * probes do not establish recovery.
                 */

                return;
            }

            if (circuitState != CircuitState.CLOSED) {

                return;
            }

            if (outcome == Outcome.SUCCESS) {

                consecutiveFailures = 0;

                return;
            }

            if (outcome == Outcome.UPSTREAM_FAILURE) {

                consecutiveFailures++;

                if (consecutiveFailures >=
                        failureThreshold) {

                    openCircuit();
                }
            }
        }
    }

    /* ==========================================
       OPEN CIRCUIT
       ========================================== */

    private void openCircuit() {

        circuitState =
                CircuitState.OPEN;

        circuitOpenedAt =
                System.currentTimeMillis();

        circuitEpoch++;

        probeRunning = false;

        log.warn(
                "AI circuit OPEN. Cooldown: {} ms",
                circuitCooldownMs
        );
    }

    /* ==========================================
       CLOSE CIRCUIT
       ========================================== */

    private void closeCircuit() {

        circuitState =
                CircuitState.CLOSED;

        consecutiveFailures = 0;

        circuitOpenedAt = 0;

        circuitEpoch++;

        probeRunning = false;

        log.info(
                "AI circuit CLOSED. Service recovered."
        );
    }

    /* ==========================================
       REQUEST PERMIT
       ========================================== */

    public final class RequestPermit
            implements AutoCloseable {

        private final String user;

        private final Admission admission;

        private final long startedAt =
                System.nanoTime();

        private final AtomicBoolean released =
                new AtomicBoolean(false);

        private volatile Outcome outcome =
                Outcome.NEUTRAL;

        private RequestPermit(

                String user,

                Admission admission

        ) {

            this.user = user;

            this.admission = admission;
        }

        public void complete(
                Outcome outcome
        ) {

            if (outcome != null) {

                this.outcome = outcome;
            }
        }

        @Override
        public void close() {

            if (!released.compareAndSet(
                    false,
                    true
            )) {

                return;
            }

            long duration =
                    (System.nanoTime() - startedAt)
                    / 1_000_000;

            try {

                switch (outcome) {

                    case SUCCESS ->
                            successfulRequests
                                    .incrementAndGet();

                    case UPSTREAM_FAILURE,
                         RATE_LIMITED ->
                            failedRequests
                                    .incrementAndGet();

                    case CANCELLED ->
                            cancelledRequests
                                    .incrementAndGet();

                    case NEUTRAL -> {
                        // No upstream outcome established.
                    }
                }

                totalDurationMs.addAndGet(duration);

                recordOutcome(
                        admission,
                        outcome
                );

            } finally {

                activeRequests.decrementAndGet();

                globalSlots.release();

                releaseUserSlot(user);
            }
        }
    }

    /* ==========================================
       METRICS SNAPSHOT
       ========================================== */

    public Map<String, Object> getMetrics() {

        Map<String, Object> metrics =
                new LinkedHashMap<>();

        long total =
                totalRequests.get();

        long rejected =
                rejectedRequests.get();

        int active =
                activeRequests.get();

        long finished =
                Math.max(
                        0,
                        total - rejected - active
                );

        metrics.put(
                "totalRequests",
                total
        );

        metrics.put(
                "successfulRequests",
                successfulRequests.get()
        );

        metrics.put(
                "failedRequests",
                failedRequests.get()
        );

        metrics.put(
                "rejectedRequests",
                rejected
        );

        metrics.put(
                "cancelledRequests",
                cancelledRequests.get()
        );

        metrics.put(
                "activeRequests",
                active
        );

        metrics.put(
                "availableSlots",
                globalSlots.availablePermits()
        );

        metrics.put(
                "maxConcurrentRequests",
                maxGlobalRequests
        );

        metrics.put(
                "maxRequestsPerUser",
                maxUserRequests
        );

        metrics.put(
                "averageDurationMs",
                finished == 0
                        ? 0
                        : totalDurationMs.get() / finished
        );

        synchronized (circuitLock) {

            metrics.put(
                    "circuitState",
                    circuitState.name()
            );

            metrics.put(
                    "consecutiveFailures",
                    consecutiveFailures
            );

            metrics.put(
                    "rateLimitCooldownSeconds",

                    Math.max(

                            0,

                            (rateLimitedUntil -
                             System.currentTimeMillis()
                             + 999) / 1000
                    )
            );
        }

        return metrics;
    }

    private long secondsRemaining(
            long milliseconds
    ) {

        return Math.max(
                1,
                (milliseconds + 999) / 1000
        );
    }
}
