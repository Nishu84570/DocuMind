
package documind.service;

import documind.dto.PdfPreparationResponse;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
public class PdfPreparationService {

    /* ==========================================
       CONFIGURATION
       ========================================== */

    private static final int MAX_PDF_BYTES =
            25 * 1024 * 1024;

    private final PdfTextExtractionService
            pdfTextExtractionService;

    private final GeminiFileService
            geminiFileService;

    private final ImageToPdfService
            imageToPdfService;

    private final boolean localTextEnabled;

    private final boolean inlineEnabled;

    /* ==========================================
       CONSTRUCTOR
       ========================================== */

    public PdfPreparationService(

            PdfTextExtractionService pdfTextExtractionService,

            GeminiFileService geminiFileService,

            ImageToPdfService imageToPdfService,

            @Value("${gemini.pdf.local-text-enabled:false}")
            boolean localTextEnabled,

            @Value("${gemini.pdf.inline-enabled:false}")
            boolean inlineEnabled

    ) {

        this.pdfTextExtractionService =
                pdfTextExtractionService;

        this.geminiFileService =
                geminiFileService;

        this.imageToPdfService =
                imageToPdfService;

        this.localTextEnabled =
                localTextEnabled;

        this.inlineEnabled =
                inlineEnabled;

        log.info(

                "PDF preparation engine configured. "
                        + "Local text enabled: {}, "
                        + "Inline enabled: {}",

                localTextEnabled,

                inlineEnabled
        );
    }

    /* ==========================================
       PREPARATION PURPOSE
       ========================================== */

    public enum PreparationPurpose {

        CHAT
    }

    /* ==========================================
       PROCESSING STRATEGY
       ========================================== */

    public enum ProcessingStrategy {

        LOCAL_TEXT,

        REMOTE_FILE
    }

    /* ==========================================
       DEFAULT PREPARATION
       ========================================== */

    public PdfPreparationResponse prepare(

            byte[] pdfBytes,

            String fileName

    ) throws IOException {

        return prepare(

                pdfBytes,

                fileName,

                "CHAT"
        );
    }

    /* ==========================================
       MAIN PREPARATION METHOD
       ========================================== */

    public PdfPreparationResponse prepare(

            byte[] pdfBytes,

            String fileName,

            String purpose

    ) throws IOException {

        long startedAt = System.nanoTime();

        requireAuthenticatedUser();

        validatePdf(pdfBytes);

        String safeFileName =
                normalizeFileName(fileName);

        PreparationPurpose preparationPurpose =
                normalizePurpose(purpose);

        log.info(

                "PDF preparation started. "
                        + "Purpose: {}, "
                        + "PDF bytes: {}",

                preparationPurpose,

                pdfBytes.length
        );

        try {

            /* ==================================
               STEP 1: LOCAL TEXT INSPECTION
               ================================== */

            PdfTextExtractionService.ExtractionResult
                    extractionResult = null;

            if (localTextEnabled) {

                extractionResult =
                        pdfTextExtractionService.extract(
                                pdfBytes
                        );

                log.info(

                        "Preparation text inspection completed. "
                                + "Type: {}, "
                                + "Pages: {}, "
                                + "Suitable: {}, "
                                + "Cache hit: {}, "
                                + "Duration: {} ms",

                        extractionResult.documentType(),

                        extractionResult.pageCount(),

                        extractionResult.suitableForTextMode(),

                        extractionResult.cacheHit(),

                        extractionResult.extractionTimeMs()
                );
            }

            /* ==================================
               STEP 2: RESOLVE PAGE COUNT
               ================================== */

            int pageCount =
                    resolvePageCount(

                            pdfBytes,

                            extractionResult
                    );

            /* ==================================
               STEP 3: LOCAL TEXT PREPARATION
               ================================== */

            boolean localTextSuitable =

                    extractionResult != null

                    && extractionResult.suitableForTextMode()

                    && extractionResult.text() != null

                    && !extractionResult.text().isBlank();

            if (localTextSuitable) {

                return buildResponse(

                        safeFileName,

                        pageCount,

                        pdfBytes.length,

                        ProcessingStrategy.LOCAL_TEXT,

                        extractionResult.cacheHit(),

                        startedAt
                );
            }

            /* ==================================
               INLINE CONFIGURATION PROTECTION
               ================================== */

            if (!localTextEnabled && inlineEnabled) {

                throw new IllegalStateException(

                        "Background chat preparation "
                                + "requires inline PDF mode "
                                + "to be disabled."
                );
            }

            /* ==================================
               STEP 4: REMOTE FILE PREPARATION
               ================================== */

            log.info(

                    "Preparing original PDF for Gemini. "
                            + "Purpose: {}, "
                            + "Pages: {}, "
                            + "PDF bytes: {}",

                    preparationPurpose,

                    pageCount,

                    pdfBytes.length
            );

            long remoteStartedAt =
                    System.nanoTime();

            GeminiFileService.RemotePdf remotePdf =
                    geminiFileService.getOrUpload(
                            pdfBytes
                    );

            /* ==================================
               STEP 5: VALIDATE REMOTE RESULT
               ================================== */

            if (remotePdf == null) {

                throw new IOException(

                        "Remote PDF preparation "
                                + "returned no document."
                );
            }

            if (remotePdf.isExpired()) {

                throw new IOException(
                        "Prepared remote PDF has expired."
                );
            }

            if (remotePdf.uri() == null

                    || remotePdf.uri().isBlank()) {

                throw new IOException(

                        "Prepared remote PDF "
                                + "has no valid URI."
                );
            }

            log.info(

                    "Remote PDF preparation successful. "
                            + "Purpose: {}, "
                            + "Duration: {} ms",

                    preparationPurpose,

                    elapsedMillis(remoteStartedAt)
            );

            /* ==================================
               STEP 6: BUILD RESPONSE
               ================================== */

            /*
             * RemotePdf does not expose a per-request
             * cache-hit indicator.
             *
             * Do not infer cache hits from duration
             * or global counters.
             */

            return buildResponse(

                    safeFileName,

                    pageCount,

                    pdfBytes.length,

                    ProcessingStrategy.REMOTE_FILE,

                    false,

                    startedAt
            );

        } catch (HttpTimeoutException exception) {

            log.warn(

                    "PDF preparation timed out. "
                            + "Purpose: {}, "
                            + "Duration: {} ms",

                    preparationPurpose,

                    elapsedMillis(startedAt)
            );

            throw exception;

        } catch (IOException exception) {

            log.warn(

                    "PDF preparation failed. "
                            + "Purpose: {}, "
                            + "Exception: {}, "
                            + "Duration: {} ms",

                    preparationPurpose,

                    exception.getClass().getSimpleName(),

                    elapsedMillis(startedAt)
            );

            throw exception;

        } catch (RuntimeException exception) {

            log.warn(

                    "PDF preparation processing error. "
                            + "Purpose: {}, "
                            + "Exception: {}, "
                            + "Duration: {} ms",

                    preparationPurpose,

                    exception.getClass().getSimpleName(),

                    elapsedMillis(startedAt)
            );

            throw exception;
        }
    }

    /* ==========================================
       PAGE COUNT RESOLUTION
       ========================================== */

    private int resolvePageCount(

            byte[] pdfBytes,

            PdfTextExtractionService.ExtractionResult
                    extractionResult

    ) throws IOException {

        if (extractionResult != null

                && extractionResult.pageCount() > 0) {

            return extractionResult.pageCount();
        }

        int pageCount =
                imageToPdfService.getPageCount(
                        pdfBytes
                );

        if (pageCount <= 0) {

            throw new IllegalArgumentException(
                    "PDF contains no pages."
            );
        }

        return pageCount;
    }

    /* ==========================================
       RESPONSE BUILDER
       ========================================== */

    private PdfPreparationResponse buildResponse(

            String fileName,

            int pageCount,

            long pdfSizeBytes,

            ProcessingStrategy strategy,

            boolean cacheHit,

            long startedAt

    ) {

        long duration =
                elapsedMillis(startedAt);

        log.info(

                "PDF preparation completed. "
                        + "Strategy: {}, "
                        + "Pages: {}, "
                        + "PDF bytes: {}, "
                        + "Duration: {} ms",

                strategy,

                pageCount,

                pdfSizeBytes,

                duration
        );

        return new PdfPreparationResponse(

                "READY",

                fileName,

                pageCount,

                pdfSizeBytes,

                strategy.name(),

                cacheHit,

                duration,

                "PDF is ready for AI processing."
        );
    }

    /* ==========================================
       PURPOSE NORMALIZATION
       ========================================== */

    private PreparationPurpose normalizePurpose(

            String purpose

    ) {

        if (purpose == null || purpose.isBlank()) {

            return PreparationPurpose.CHAT;
        }

        String normalized =
                purpose.strip()
                        .toUpperCase(Locale.ROOT);

        if (!"CHAT".equals(normalized)) {

            throw new IllegalArgumentException(

                    "Invalid preparation purpose. "
                            + "Allowed value: CHAT."
            );
        }

        return PreparationPurpose.CHAT;
    }

    /* ==========================================
       AUTHENTICATION PROTECTION
       ========================================== */

    private void requireAuthenticatedUser() {

        Authentication authentication =
                SecurityContextHolder

                        .getContext()

                        .getAuthentication();

        if (authentication == null

                || !authentication.isAuthenticated()

                || authentication instanceof
                        AnonymousAuthenticationToken

                || authentication.getName() == null

                || authentication.getName().isBlank()) {

            throw new AccessDeniedException(
                    "Authentication is required."
            );
        }
    }

    /* ==========================================
       PDF VALIDATION
       ========================================== */

    private void validatePdf(byte[] pdfBytes) {

        if (pdfBytes == null || pdfBytes.length < 5) {

            throw new IllegalArgumentException(
                    "PDF file is empty or invalid."
            );
        }

        if (pdfBytes.length > MAX_PDF_BYTES) {

            throw new IllegalArgumentException(
                    "PDF file exceeds the 25 MB limit."
            );
        }

        boolean validHeader =

                pdfBytes[0] == '%'

                && pdfBytes[1] == 'P'

                && pdfBytes[2] == 'D'

                && pdfBytes[3] == 'F'

                && pdfBytes[4] == '-';

        if (!validHeader) {

            throw new IllegalArgumentException(
                    "Invalid PDF file format."
            );
        }
    }

    /* ==========================================
       FILE NAME NORMALIZATION
       ========================================== */

    private String normalizeFileName(

            String fileName

    ) {

        if (fileName == null || fileName.isBlank()) {

            return "document.pdf";
        }

        String normalized =
                fileName.replace('\\', '/');

        int lastSlash =
                normalized.lastIndexOf('/');

        if (lastSlash >= 0) {

            normalized =
                    normalized.substring(
                            lastSlash + 1
                    );
        }

        normalized = normalized

                .replaceAll("\\p{Cntrl}", "")

                .strip();

        if (normalized.isBlank()) {

            return "document.pdf";
        }

        if (normalized.length() > 255) {

            normalized =
                    normalized.substring(0, 255);
        }

        return normalized;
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
