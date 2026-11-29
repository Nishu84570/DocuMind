package documind.service;

import lombok.extern.slf4j.Slf4j;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.awt.geom.Point2D;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Slf4j
@Service
public class PdfTextExtractionService {

    /* ==========================================
       CONFIGURATION
       ========================================== */

    private static final int MAX_PDF_BYTES =
            25 * 1024 * 1024;

    private static final int MIN_LATIN_LETTERS =
            100;

    private static final int MIN_SUSPICIOUS_MAPPINGS =
            3;

    private static final double LATIN_DOMINANCE_THRESHOLD =
            0.90;

    private final boolean textExtractionEnabled;

    private final int maxPages;

    private final int minCharsPerPage;

    private final int maxTextCharacters;

    private final int maxCacheEntries;

    private final long maxCacheBytes;

    private final Duration cacheTtl;

    /* ==========================================
       THREAD-SAFE BOUNDED LRU CACHE
       ========================================== */

    private final Object cacheLock = new Object();

    private final Map<String, CacheEntry> textCache =
            new LinkedHashMap<>(32, 0.75f, true);

    private long currentCacheBytes = 0;

    /* ==========================================
       CONSTRUCTOR
       ========================================== */

    public PdfTextExtractionService(

            @Value("${gemini.pdf.text-enabled:true}")
            boolean textExtractionEnabled,

            @Value("${gemini.pdf.text-max-pages:150}")
            int maxPages,

            @Value("${gemini.pdf.text-min-chars-per-page:100}")
            int minCharsPerPage,

            @Value("${gemini.pdf.text-max-characters:150000}")
            int maxTextCharacters,

            @Value("${gemini.pdf.text-cache-max-entries:100}")
            int maxCacheEntries,

            @Value("${gemini.pdf.text-cache-max-bytes:33554432}")
            long maxCacheBytes,

            @Value("${gemini.pdf.text-cache-ttl-minutes:60}")
            long cacheTtlMinutes

    ) {

        this.textExtractionEnabled =
                textExtractionEnabled;

        this.maxPages =
                Math.max(1, Math.min(maxPages, 300));

        this.minCharsPerPage =
                Math.max(20, minCharsPerPage);

        this.maxTextCharacters =
                Math.max(
                        1000,
                        Math.min(maxTextCharacters, 500000)
                );

        this.maxCacheEntries =
                Math.max(
                        1,
                        Math.min(maxCacheEntries, 500)
                );

        this.maxCacheBytes =
                Math.max(
                        1024 * 1024,
                        Math.min(
                                maxCacheBytes,
                                128L * 1024 * 1024
                        )
                );

        this.cacheTtl = Duration.ofMinutes(
                Math.max(
                        1,
                        Math.min(cacheTtlMinutes, 1440)
                )
        );

        log.info(
                "Quality-aware PDF text extraction engine configured. "
                        + "Enabled: {}, "
                        + "Max pages: {}, "
                        + "Max characters: {}, "
                        + "Cache entries: {}, "
                        + "Cache bytes: {}, "
                        + "Cache TTL: {} minutes",

                this.textExtractionEnabled,
                this.maxPages,
                this.maxTextCharacters,
                this.maxCacheEntries,
                this.maxCacheBytes,
                this.cacheTtl.toMinutes()
        );
    }

    /* ==========================================
       DOCUMENT CLASSIFICATION
       ========================================== */

    public enum DocumentType {

        TEXT_RICH,

        MIXED_CONTENT,

        IMAGE_BASED_OR_NO_TEXT,

        TOO_LARGE,

        EXTRACTION_FAILED,

        DISABLED
    }

    /* ==========================================
       PAGE INFORMATION
       ========================================== */

    public record PageInformation(

            int pageNumber,

            int characterCount,

            int imageCount,

            boolean vectorGraphicsPresent,

            boolean textRich

    ) {}

    /* ==========================================
       EXTRACTION RESULT
       ========================================== */

    public record ExtractionResult(

            DocumentType documentType,

            String text,

            int pageCount,

            int textRichPages,

            int emptyTextPages,

            int pagesWithImages,

            int pagesWithVectorGraphics,

            int characterCount,

            long originalPdfBytes,

            long extractedTextBytes,

            double payloadReductionPercentage,

            long extractionTimeMs,

            boolean suitableForTextMode,

            boolean cacheHit,

            String reason,

            List<PageInformation> pages

    ) {

        public double textCoveragePercentage() {

            if (pageCount <= 0) {

                return 0.0;
            }

            return textRichPages * 100.0 / pageCount;
        }

        public boolean shouldUseRemotePdf() {

            return !suitableForTextMode;
        }
    }

    /* ==========================================
       INTERNAL CACHE ENTRY
       ========================================== */

    private record CacheEntry(

            ExtractionResult result,

            Instant expiresAt,

            long estimatedBytes

    ) {

        boolean isExpired() {

            return !Instant.now().isBefore(expiresAt);
        }
    }

    /* ==========================================
       INTERNAL QUALITY REPORT
       ========================================== */

    private record TextQualityReport(

            long totalLetters,

            long latinLetters,

            long replacementCharacters,

            long privateUseCharacters,

            long suspiciousControlCharacters,

            long suspiciousMappingCharacters,

            long embeddedMappingCharacters,

            long hangulCharacters,

            boolean latinDominant,

            boolean reliable,

            String reason

    ) {}

    /* ==========================================
       PUBLIC EXTRACTION METHOD
       ========================================== */

    public ExtractionResult extract(byte[] pdfBytes) {

        long startedAt = System.nanoTime();

        validatePdf(pdfBytes);

        if (!textExtractionEnabled) {

            return unavailableResult(
                    DocumentType.DISABLED,
                    pdfBytes.length,
                    0,
                    "Text extraction is disabled.",
                    startedAt
            );
        }

        String userScope = currentUserScope();

        String cacheKey = userScope == null
                ? null
                : userScope + ":" + fingerprint(pdfBytes);

        /* ======================================
           CACHE LOOKUP
           ====================================== */

        if (cacheKey != null) {

            ExtractionResult cached =
                    findCached(cacheKey);

            if (cached != null) {

                log.info(
                        "PDF inspection cache HIT. "
                                + "Pages: {}, "
                                + "Characters: {}, "
                                + "Suitable: {}, "
                                + "Lookup time: {} ms",

                        cached.pageCount(),
                        cached.characterCount(),
                        cached.suitableForTextMode(),
                        elapsedMillis(startedAt)
                );

                return withCacheHit(
                        cached,
                        elapsedMillis(startedAt)
                );
            }
        }

        log.info(
                "PDF inspection cache MISS. PDF bytes: {}",
                pdfBytes.length
        );

        ExtractionResult result;

        try {

            result = extractDocument(
                    pdfBytes,
                    startedAt
            );

        } catch (IOException | RuntimeException exception) {

            log.warn(
                    "Local PDF extraction failed. "
                            + "Remote PDF processing recommended. "
                            + "Error type: {}",

                    exception.getClass().getSimpleName()
            );

            return unavailableResult(
                    DocumentType.EXTRACTION_FAILED,
                    pdfBytes.length,
                    0,
                    "Local text extraction failed.",
                    startedAt
            );
        }

        /* ======================================
           CACHE APPROVED TEXT OR REJECTION METADATA
           ====================================== */

        if (cacheKey != null
                && isCacheable(result)) {

            saveCached(cacheKey, result);
        }

        log.info(
                "PDF text inspection completed. "
                        + "Type: {}, "
                        + "Pages: {}, "
                        + "Text-rich pages: {}, "
                        + "Image pages: {}, "
                        + "Vector graphics pages: {}, "
                        + "Text bytes: {}, "
                        + "Payload reduction: {}%, "
                        + "Duration: {} ms, "
                        + "Text mode candidate: {}, "
                        + "Reason: {}",

                result.documentType(),
                result.pageCount(),
                result.textRichPages(),
                result.pagesWithImages(),
                result.pagesWithVectorGraphics(),
                result.extractedTextBytes(),

                Math.round(
                        result.payloadReductionPercentage()
                                * 100.0
                ) / 100.0,

                result.extractionTimeMs(),
                result.suitableForTextMode(),
                result.reason()
        );

        return result;
    }

    /* ==========================================
       CACHE ELIGIBILITY
       ========================================== */

    private boolean isCacheable(
            ExtractionResult result
    ) {

        if (result.suitableForTextMode()) {

            return true;
        }

        /*
         * Cache deterministic rejection metadata.
         *
         * Rejected results contain no extracted text.
         * Transient extraction failures are not cached.
         */

        return result.text().isEmpty()

                && (

                result.documentType()
                        == DocumentType.MIXED_CONTENT

                || result.documentType()
                        == DocumentType.IMAGE_BASED_OR_NO_TEXT

                || result.documentType()
                        == DocumentType.TOO_LARGE
        );
    }

    /* ==========================================
       PDFBOX DOCUMENT EXTRACTION
       ========================================== */

    private ExtractionResult extractDocument(

            byte[] pdfBytes,

            long startedAt

    ) throws IOException {

        try (
                PDDocument document =
                        Loader.loadPDF(pdfBytes)
        ) {

            int pageCount =
                    document.getNumberOfPages();

            if (pageCount == 0) {

                return unavailableResult(
                        DocumentType.EXTRACTION_FAILED,
                        pdfBytes.length,
                        0,
                        "PDF contains no pages.",
                        startedAt
                );
            }

            if (pageCount > maxPages) {

                return unavailableResult(
                        DocumentType.TOO_LARGE,
                        pdfBytes.length,
                        pageCount,
                        "PDF exceeds local extraction page limit.",
                        startedAt
                );
            }

            if (!document.getCurrentAccessPermission()
                    .canExtractContent()) {

                return unavailableResult(
                        DocumentType.EXTRACTION_FAILED,
                        pdfBytes.length,
                        pageCount,
                        "PDF does not permit text extraction.",
                        startedAt
                );
            }

            QualityAwareTextStripper stripper =
                    new QualityAwareTextStripper();

            stripper.setSortByPosition(true);

            StringBuilder completeText =
                    new StringBuilder();

            List<PageInformation> pageDetails =
                    new ArrayList<>(pageCount);

            int textRichPages = 0;

            int emptyTextPages = 0;

            int pagesWithImages = 0;

            int pagesWithVectorGraphics = 0;

            int totalCharacters = 0;

            int unreliablePages = 0;

            int pagesWithAnnotations = 0;

            /* ==================================
               PAGE-BY-PAGE EXTRACTION
               ================================== */

            for (int pageNumber = 1;
                 pageNumber <= pageCount;
                 pageNumber++) {

                stripper.setStartPage(pageNumber);

                stripper.setEndPage(pageNumber);

                String pageText = normalizeText(
                        stripper.getText(document)
                );

                int characterCount =
                        pageText.length();

                totalCharacters += characterCount;

                if (characterCount == 0) {

                    emptyTextPages++;
                }

                boolean textRich =
                        characterCount >= minCharsPerPage;

                if (textRich) {

                    textRichPages++;
                }

                /* ==============================
                   PAGE QUALITY INSPECTION
                   ============================== */

                TextQualityReport pageQuality =
                        inspectTextQuality(pageText);

                if (!pageQuality.reliable()) {

                    unreliablePages++;

                    log.debug(
                            "PDF page quality rejected. "
                                    + "Page: {}, "
                                    + "Suspicious mappings: {}, "
                                    + "Embedded mappings: {}, "
                                    + "Reason: {}",

                            pageNumber,

                            pageQuality
                                    .suspiciousMappingCharacters(),

                            pageQuality
                                    .embeddedMappingCharacters(),

                            pageQuality.reason()
                    );
                }

                /* ==============================
                   PAGE GRAPHICS INSPECTION
                   ============================== */

                PDPage page =
                        document.getPage(pageNumber - 1);

                PageGraphicsInspector inspector =
                        new PageGraphicsInspector(page);

                inspector.processPage(page);

                int imageCount =
                        inspector.getImageCount();

                boolean vectorGraphics =
                        inspector.hasVectorGraphics();

                if (imageCount > 0) {

                    pagesWithImages++;
                }

                if (vectorGraphics) {

                    pagesWithVectorGraphics++;
                }

                /*
                 * Annotations may contain information
                 * absent from ordinary text extraction.
                 */

                if (!page.getAnnotations().isEmpty()) {

                    pagesWithAnnotations++;
                }

                pageDetails.add(

                        new PageInformation(
                                pageNumber,
                                characterCount,
                                imageCount,
                                vectorGraphics,
                                textRich
                        )
                );

                String pageHeader =
                        "\n\n--- PAGE "
                                + pageNumber
                                + " ---\n\n";

                long nextLength =

                        (long) completeText.length()

                        + pageHeader.length()

                        + pageText.length();

                /*
                 * Never silently truncate the document.
                 */

                if (nextLength > maxTextCharacters) {

                    return unavailableResult(
                            DocumentType.TOO_LARGE,
                            pdfBytes.length,
                            pageCount,
                            "Extracted text exceeds configured limit.",
                            startedAt
                    );
                }

                completeText.append(pageHeader);

                completeText.append(pageText);
            }

            /* ==================================
               DOCUMENT-LEVEL QUALITY INSPECTION
               ================================== */

            String extractedText =
                    completeText.toString().strip();

            TextQualityReport qualityReport =
                    inspectTextQuality(extractedText);

            int missingUnicodePositions =
                    stripper.getMissingUnicodePositions();

            int identityMappingFontCount =
                    stripper.getIdentityMappingFontCount();

            boolean qualityApproved =

                    qualityReport.reliable()

                    && unreliablePages == 0

                    && missingUnicodePositions == 0;

            log.info(
                    "PDF extraction quality report. "
                            + "Reliable: {}, "
                            + "Unreliable pages: {}, "
                            + "Replacement characters: {}, "
                            + "Private-use characters: {}, "
                            + "Suspicious controls: {}, "
                            + "Suspicious mappings: {}, "
                            + "Embedded mappings: {}, "
                            + "Hangul characters: {}, "
                            + "Missing Unicode positions: {}, "
                            + "Identity mapping fonts: {}, "
                            + "Annotation pages: {}, "
                            + "Reason: {}",

                    qualityApproved,

                    unreliablePages,

                    qualityReport.replacementCharacters(),

                    qualityReport.privateUseCharacters(),

                    qualityReport.suspiciousControlCharacters(),

                    qualityReport.suspiciousMappingCharacters(),

                    qualityReport.embeddedMappingCharacters(),

                    qualityReport.hangulCharacters(),

                    missingUnicodePositions,

                    identityMappingFontCount,

                    pagesWithAnnotations,

                    qualityReport.reason()
            );

            /* ==================================
               PAYLOAD METRICS
               ================================== */

            long extractedBytes =
                    extractedText.getBytes(
                            StandardCharsets.UTF_8
                    ).length;

            double reductionPercentage =

                    (1.0 - extractedBytes
                            / (double) pdfBytes.length)

                            * 100.0;

            /* ==================================
               QUALITY-AWARE CLASSIFICATION
               ================================== */

            DocumentType documentType;

            boolean suitableForTextMode;

            String reason;

            if (emptyTextPages == pageCount) {

                documentType =
                        DocumentType.IMAGE_BASED_OR_NO_TEXT;

                suitableForTextMode = false;

                reason =
                        "No extractable document text.";

            } else if (!qualityApproved) {

                documentType =
                        DocumentType.MIXED_CONTENT;

                suitableForTextMode = false;

                if (!qualityReport.reliable()) {

                    reason =
                            "Text quality rejected: "
                                    + qualityReport.reason();

                } else if (missingUnicodePositions > 0) {

                    reason =
                            "Text quality rejected: "
                                    + "missing Unicode mappings.";

                } else {

                    reason =
                            "Text quality rejected: "
                                    + "unreliable page extraction.";
                }

            } else if (identityMappingFontCount > 0) {

                /*
                 * Conservative fallback for fonts with
                 * explicit Identity ToUnicode mappings.
                 *
                 * This does not mean every such font is
                 * corrupted, but fidelity is uncertain.
                 */

                documentType =
                        DocumentType.MIXED_CONTENT;

                suitableForTextMode = false;

                reason =
                        "Font mapping reliability could not "
                                + "be established.";

            } else if (pagesWithAnnotations > 0) {

                documentType =
                        DocumentType.MIXED_CONTENT;

                suitableForTextMode = false;

                reason =
                        "Document contains page annotations.";

            } else if (

                    textRichPages == pageCount

                    && pagesWithImages == 0

                    && pagesWithVectorGraphics == 0

                    && extractedBytes < pdfBytes.length

            ) {

                documentType =
                        DocumentType.TEXT_RICH;

                suitableForTextMode = true;

                reason =
                        "Document passed local text "
                                + "quality heuristics.";

            } else {

                documentType =
                        DocumentType.MIXED_CONTENT;

                suitableForTextMode = false;

                reason =
                        "Document requires original PDF processing.";
            }

            if (!suitableForTextMode) {

                log.info(
                        "Local PDF text rejected. "
                                + "Original PDF fallback recommended. "
                                + "Reason: {}",

                        reason
                );
            }

            /*
             * Never expose rejected text to the
             * downstream AI processing service.
             */

            return new ExtractionResult(

                    documentType,

                    suitableForTextMode
                            ? extractedText
                            : "",

                    pageCount,

                    textRichPages,

                    emptyTextPages,

                    pagesWithImages,

                    pagesWithVectorGraphics,

                    totalCharacters,

                    pdfBytes.length,

                    extractedBytes,

                    reductionPercentage,

                    elapsedMillis(startedAt),

                    suitableForTextMode,

                    false,

                    reason,

                    List.copyOf(pageDetails)
            );
        }
    }

    /* ==========================================
       UNICODE TEXT NORMALIZATION
       ========================================== */

    private String normalizeText(String text) {

        if (text == null || text.isEmpty()) {

            return "";
        }

        /*
         * Normalize standard typographic ligatures.
         *
         * Do not apply global NFKC normalization.
         * Mathematical and multilingual symbols
         * must retain their meaning.
         *
         * Do not silently remove null characters.
         * They must be available for quality checks.
         */

        String normalized = text

                .replace("\uFB00", "ff")

                .replace("\uFB01", "fi")

                .replace("\uFB02", "fl")

                .replace("\uFB03", "ffi")

                .replace("\uFB04", "ffl")

                .replace("\uFB05", "st")

                .replace("\uFB06", "st")

                .replace("\u00A0", " ")

                .replace("\r\n", "\n")

                .replace('\r', '\n');

        normalized = Normalizer.normalize(
                normalized,
                Normalizer.Form.NFC
        );

        return normalized.strip();
    }

    /* ==========================================
       CONTEXTUAL TEXT QUALITY INSPECTION
       ========================================== */

    private TextQualityReport inspectTextQuality(
            String text
    ) {

        long totalLetters = 0;

        long latinLetters = 0;

        long replacementCharacters = 0;

        long privateUseCharacters = 0;

        long suspiciousControlCharacters = 0;

        long suspiciousMappingCharacters = 0;

        long embeddedMappingCharacters = 0;

        long hangulCharacters = 0;

        int[] codePoints =
                text.codePoints().toArray();

        for (int index = 0;
             index < codePoints.length;
             index++) {

            int codePoint = codePoints[index];

            Character.UnicodeScript script =
                    Character.UnicodeScript.of(codePoint);

            if (Character.isLetter(codePoint)) {

                totalLetters++;

                if (script
                        == Character.UnicodeScript.LATIN) {

                    latinLetters++;
                }
            }

            if (codePoint == 0xFFFD) {

                replacementCharacters++;
            }

            if (Character.getType(codePoint)
                    == Character.PRIVATE_USE) {

                privateUseCharacters++;
            }

            if (

                    Character.isISOControl(codePoint)

                    && codePoint != '\n'

                    && codePoint != '\r'

                    && codePoint != '\t'

            ) {

                suspiciousControlCharacters++;
            }

            if (script
                    == Character.UnicodeScript.HANGUL) {

                hangulCharacters++;
            }

            if (isKnownMappingRisk(codePoint)) {

                suspiciousMappingCharacters++;

                boolean previousLatin =
                        index > 0

                        && isAsciiLetter(
                                codePoints[index - 1]
                        );

                boolean nextLatin =
                        index + 1 < codePoints.length

                        && isAsciiLetter(
                                codePoints[index + 1]
                        );

                if (previousLatin && nextLatin) {

                    embeddedMappingCharacters++;
                }
            }
        }

        boolean latinDominant =

                totalLetters >= MIN_LATIN_LETTERS

                && latinLetters / (double) totalLetters
                        >= LATIN_DOMINANCE_THRESHOLD;

        boolean reliable = true;

        String reason =
                "No detected text quality violations.";

        /* ======================================
           HARD CORRUPTION SIGNALS
           ====================================== */

        if (replacementCharacters > 0) {

            reliable = false;

            reason =
                    "Unicode replacement characters detected.";

        } else if (privateUseCharacters > 0) {

            reliable = false;

            reason =
                    "Unresolved private-use glyphs detected.";

        } else if (suspiciousControlCharacters > 0) {

            reliable = false;

            reason =
                    "Unexpected control characters detected.";

        /* ======================================
           CONTEXTUAL FONT MAPPING SIGNALS
           ====================================== */

        } else if (

                latinDominant

                && embeddedMappingCharacters
                        >= MIN_SUSPICIOUS_MAPPINGS

        ) {

            reliable = false;

            reason =
                    "Repeated suspicious Unicode mappings "
                            + "inside Latin words.";

        } else if (

                latinDominant

                && suspiciousMappingCharacters
                        >= MIN_SUSPICIOUS_MAPPINGS

                && hangulCharacters > 0

        ) {

            reliable = false;

            reason =
                    "Combined font mapping anomalies "
                            + "detected in Latin-dominant text.";
        }

        return new TextQualityReport(

                totalLetters,

                latinLetters,

                replacementCharacters,

                privateUseCharacters,

                suspiciousControlCharacters,

                suspiciousMappingCharacters,

                embeddedMappingCharacters,

                hangulCharacters,

                latinDominant,

                reliable,

                reason
        );
    }

    /* ==========================================
       KNOWN MAPPING RISK CHARACTERS
       ========================================== */

    private boolean isKnownMappingRisk(
            int codePoint
    ) {

        /*
         * These characters are valid Unicode.
         *
         * They are not automatically corrupted.
         * Repeated occurrences in Latin word contexts
         * are treated as a conservative risk signal.
         *
         * No automatic character replacement.
         */

        return switch (codePoint) {

            case 0x019E, // ƞ
                 0x019F, // Ɵ
                 0x0275, // ɵ
                 0x01A9, // Ʃ
                 0x0283, // ʃ
                 0x0145, // Ņ
                 0x0146, // ņ
                 0x014C, // Ō
                 0x014D, // ō
                 0x01AB  // ƫ
                    -> true;

            default -> false;
        };
    }

    private boolean isAsciiLetter(int codePoint) {

        return

                (codePoint >= 'A'
                        && codePoint <= 'Z')

                ||

                (codePoint >= 'a'
                        && codePoint <= 'z');
    }

    /* ==========================================
       QUALITY-AWARE PDF TEXT STRIPPER
       ========================================== */

    private static final class QualityAwareTextStripper
            extends PDFTextStripper {

        private int missingUnicodePositions;

        private final Set<PDFont> inspectedFonts =

                Collections.newSetFromMap(
                        new IdentityHashMap<>()
                );

        private final Set<PDFont> identityMappingFonts =

                Collections.newSetFromMap(
                        new IdentityHashMap<>()
                );

        private QualityAwareTextStripper()
                throws IOException {

            super();
        }

        @Override
        protected void processTextPosition(
                TextPosition textPosition
        ) {

            if (textPosition != null) {

                String unicode =
                        textPosition.getUnicode();

                if (unicode == null
                        || unicode.isEmpty()) {

                    missingUnicodePositions++;
                }

                PDFont font =
                        textPosition.getFont();

                if (font != null
                        && inspectedFonts.add(font)) {

                    inspectFontMapping(font);
                }
            }

            super.processTextPosition(textPosition);
        }

        private void inspectFontMapping(PDFont font) {

            /*
             * Inspect explicitly declared ToUnicode
             * identity mappings.
             *
             * This is a limited structural check,
             * not a complete CMap validity verifier.
             */

            var mapping =
                    font.getCOSObject()
                            .getDictionaryObject(
                                    COSName.TO_UNICODE
                            );

            if (mapping instanceof COSName name) {

                String mappingName =
                        name.getName();

                if ("Identity-H".equals(mappingName)

                        || "Identity-V".equals(mappingName)) {

                    identityMappingFonts.add(font);
                }
            }
        }

        int getMissingUnicodePositions() {

            return missingUnicodePositions;
        }

        int getIdentityMappingFontCount() {

            return identityMappingFonts.size();
        }
    }

    /* ==========================================
       PAGE GRAPHICS INSPECTOR
       ========================================== */

    private static final class PageGraphicsInspector
            extends PDFGraphicsStreamEngine {

        private int imageCount;

        private boolean vectorGraphics;

        private Point2D currentPoint;

        private Point2D subpathStart;

        private boolean pathHasGeometry;

        private PageGraphicsInspector(PDPage page) {

            super(page);
        }

        int getImageCount() {

            return imageCount;
        }

        boolean hasVectorGraphics() {

            return vectorGraphics;
        }

        @Override
        public void drawImage(PDImage image) {

            imageCount++;
        }

        @Override
        public void appendRectangle(

                Point2D p0,

                Point2D p1,

                Point2D p2,

                Point2D p3

        ) {

            currentPoint = p0;

            subpathStart = p0;

            pathHasGeometry = true;
        }

        @Override
        public void moveTo(float x, float y) {

            currentPoint =
                    new Point2D.Float(x, y);

            subpathStart = currentPoint;
        }

        @Override
        public void lineTo(float x, float y) {

            currentPoint =
                    new Point2D.Float(x, y);

            pathHasGeometry = true;
        }

        @Override
        public void curveTo(

                float x1,

                float y1,

                float x2,

                float y2,

                float x3,

                float y3

        ) {

            currentPoint =
                    new Point2D.Float(x3, y3);

            pathHasGeometry = true;
        }

        @Override
        public Point2D getCurrentPoint() {

            return currentPoint;
        }

        @Override
        public void closePath() {

            currentPoint = subpathStart;
        }

        @Override
        public void clip(int windingRule) {

            // Clipping alone is not painted graphics.
        }

        @Override
        public void endPath() {

            resetPath();
        }

        @Override
        public void strokePath() {

            markPaintedPath();
        }

        @Override
        public void fillPath(int windingRule) {

            markPaintedPath();
        }

        @Override
        public void fillAndStrokePath(
                int windingRule
        ) {

            markPaintedPath();
        }

        @Override
        public void shadingFill(
                COSName shadingName
        ) {

            vectorGraphics = true;
        }

        private void markPaintedPath() {

            if (pathHasGeometry) {

                vectorGraphics = true;
            }

            resetPath();
        }

        private void resetPath() {

            currentPoint = null;

            subpathStart = null;

            pathHasGeometry = false;
        }
    }

    /* ==========================================
       CACHE LOOKUP
       ========================================== */

    private ExtractionResult findCached(
            String key
    ) {

        synchronized (cacheLock) {

            CacheEntry entry =
                    textCache.get(key);

            if (entry == null) {

                return null;
            }

            if (entry.isExpired()) {

                textCache.remove(key);

                currentCacheBytes -=
                        entry.estimatedBytes();

                return null;
            }

            return entry.result();
        }
    }

    /* ==========================================
       CACHE STORAGE
       ========================================== */

    private void saveCached(

            String key,

            ExtractionResult result

    ) {

        long estimatedBytes =

                2L * result.text().length()

                + 256L * result.pages().size()

                + 2L * result.reason().length()

                + 2048L

                + 2L * key.length();

        if (estimatedBytes > maxCacheBytes) {

            return;
        }

        synchronized (cacheLock) {

            removeExpiredEntries();

            CacheEntry previous =
                    textCache.remove(key);

            if (previous != null) {

                currentCacheBytes -=
                        previous.estimatedBytes();
            }

            while (

                    textCache.size() >= maxCacheEntries

                    || currentCacheBytes + estimatedBytes
                            > maxCacheBytes

            ) {

                Iterator<Map.Entry<String, CacheEntry>>
                        iterator =

                        textCache.entrySet().iterator();

                if (!iterator.hasNext()) {

                    break;
                }

                Map.Entry<String, CacheEntry> oldest =
                        iterator.next();

                currentCacheBytes -=
                        oldest.getValue().estimatedBytes();

                iterator.remove();
            }

            CacheEntry entry = new CacheEntry(

                    result,

                    Instant.now().plus(cacheTtl),

                    estimatedBytes
            );

            textCache.put(key, entry);

            currentCacheBytes += estimatedBytes;

            log.debug(
                    "PDF inspection result cached. "
                            + "Suitable: {}, "
                            + "Entries: {}, "
                            + "Estimated cache bytes: {}",

                    result.suitableForTextMode(),

                    textCache.size(),

                    currentCacheBytes
            );
        }
    }

    /* ==========================================
       REMOVE EXPIRED CACHE ENTRIES
       ========================================== */

    private void removeExpiredEntries() {

        Iterator<Map.Entry<String, CacheEntry>>
                iterator =

                textCache.entrySet().iterator();

        while (iterator.hasNext()) {

            CacheEntry entry =
                    iterator.next().getValue();

            if (entry.isExpired()) {

                currentCacheBytes -=
                        entry.estimatedBytes();

                iterator.remove();
            }
        }
    }

    /* ==========================================
       USER-SCOPED CACHE INVALIDATION
       ========================================== */

    public void invalidate(byte[] pdfBytes) {

        validatePdf(pdfBytes);

        String userScope =
                currentUserScope();

        if (userScope == null) {

            return;
        }

        String key =
                userScope + ":" + fingerprint(pdfBytes);

        synchronized (cacheLock) {

            CacheEntry removed =
                    textCache.remove(key);

            if (removed != null) {

                currentCacheBytes -=
                        removed.estimatedBytes();
            }
        }
    }

    /* ==========================================
       CACHE METRICS
       ========================================== */

    public Map<String, Object> getCacheMetrics() {

        synchronized (cacheLock) {

            removeExpiredEntries();

            long approvedDocuments =

                    textCache.values()
                            .stream()
                            .filter(entry ->
                                    entry.result()
                                            .suitableForTextMode()
                            )
                            .count();

            long rejectedDocuments =

                    textCache.size()
                            - approvedDocuments;

            return Map.of(

                    "cachedDocuments",
                    textCache.size(),

                    "approvedDocuments",
                    approvedDocuments,

                    "rejectedDocuments",
                    rejectedDocuments,

                    "estimatedCacheBytes",
                    currentCacheBytes,

                    "maxCacheBytes",
                    maxCacheBytes,

                    "maxCacheEntries",
                    maxCacheEntries,

                    "cacheTtlMinutes",
                    cacheTtl.toMinutes()
            );
        }
    }

    /* ==========================================
       COPY CACHED RESULT
       ========================================== */

    private ExtractionResult withCacheHit(

            ExtractionResult result,

            long lookupTimeMs

    ) {

        return new ExtractionResult(

                result.documentType(),

                result.text(),

                result.pageCount(),

                result.textRichPages(),

                result.emptyTextPages(),

                result.pagesWithImages(),

                result.pagesWithVectorGraphics(),

                result.characterCount(),

                result.originalPdfBytes(),

                result.extractedTextBytes(),

                result.payloadReductionPercentage(),

                lookupTimeMs,

                result.suitableForTextMode(),

                true,

                result.reason(),

                result.pages()
        );
    }

    /* ==========================================
       UNAVAILABLE EXTRACTION RESULT
       ========================================== */

    private ExtractionResult unavailableResult(

            DocumentType documentType,

            long originalBytes,

            int pageCount,

            String reason,

            long startedAt

    ) {

        return new ExtractionResult(

                documentType,

                "",

                pageCount,

                0,

                0,

                0,

                0,

                0,

                originalBytes,

                0,

                0.0,

                elapsedMillis(startedAt),

                false,

                false,

                reason,

                List.of()
        );
    }

    /* ==========================================
       USER IDENTIFICATION
       ========================================== */

    private String currentUserScope() {

        Authentication authentication =

                SecurityContextHolder.getContext()
                        .getAuthentication();

        if (

                authentication == null

                || !authentication.isAuthenticated()

                || authentication
                        instanceof AnonymousAuthenticationToken

        ) {

            return null;
        }

        String name =
                authentication.getName();

        return name == null || name.isBlank()

                ? null

                : name;
    }

    /* ==========================================
       SHA-256 DOCUMENT FINGERPRINT
       ========================================== */

    private String fingerprint(byte[] pdfBytes) {

        try {

            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            return HexFormat.of().formatHex(

                    digest.digest(pdfBytes)
            );

        } catch (NoSuchAlgorithmException exception) {

            throw new IllegalStateException(

                    "SHA-256 is unavailable.",

                    exception
            );
        }
    }

    /* ==========================================
       PDF VALIDATION
       ========================================== */

    private void validatePdf(byte[] pdfBytes) {

        if (pdfBytes == null
                || pdfBytes.length == 0) {

            throw new IllegalArgumentException(
                    "PDF cannot be empty."
            );
        }

        if (pdfBytes.length > MAX_PDF_BYTES) {

            throw new IllegalArgumentException(
                    "PDF exceeds the maximum allowed size."
            );
        }

        if (

                pdfBytes.length < 5

                || pdfBytes[0] != '%'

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
       PERFORMANCE UTILITY
       ========================================== */

    private long elapsedMillis(long startedAt) {

        return (System.nanoTime() - startedAt)
                / 1_000_000;
    }
}