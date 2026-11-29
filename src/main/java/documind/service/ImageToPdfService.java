package documind.service;

import lombok.extern.slf4j.Slf4j;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

@Slf4j
@Service
public class ImageToPdfService {

    /* ==========================================
       PDF CONFIGURATION
       ========================================== */

    private static final float NO_MARGIN = 0f;

    private static final float SMALL_MARGIN = 18f;

    private static final float LARGE_MARGIN = 36f;

    private static final float MAX_FIT_DIMENSION = 1440f;

    /* ==========================================
       SUPPORTED PAGE ORIENTATIONS
       ========================================== */

    public enum PageOrientation {

        PORTRAIT,

        LANDSCAPE
    }

    /* ==========================================
       SUPPORTED PAGE SIZES
       ========================================== */

    public enum PageSize {

        A4,

        A3,

        A5,

        LETTER,

        LEGAL,

        FIT
    }

    /* ==========================================
       SUPPORTED PAGE MARGINS
       ========================================== */

    public enum PageMargin {

        NONE,

        SMALL,

        LARGE
    }

    /* ==========================================
       CONVERSION OPTIONS
       ========================================== */

    public record ConversionOptions(

            PageOrientation orientation,

            PageSize pageSize,

            PageMargin margin

    ) {

        public ConversionOptions {

            if (orientation == null) {

                throw new IllegalArgumentException(
                        "Page orientation is required."
                );
            }

            if (pageSize == null) {

                throw new IllegalArgumentException(
                        "Page size is required."
                );
            }

            if (margin == null) {

                throw new IllegalArgumentException(
                        "Page margin is required."
                );
            }
        }
    }

    /* ==========================================
       BACKWARD COMPATIBILITY

       Existing Convert & Analyze functionality
       continues using A4 portrait and 36pt margin.
       ========================================== */

    public byte[] convertImagesToPdf(

            List<MultipartFile> images

    ) throws IOException {

        return convertImagesToPdf(

                images,

                "PORTRAIT",

                "A4",

                "LARGE"
        );
    }

    /* ==========================================
       EXISTING ORIENTATION-BASED CONVERSION
       ========================================== */

    public byte[] convertImagesToPdf(

            List<MultipartFile> images,

            String orientation

    ) throws IOException {

        return convertImagesToPdf(

                images,

                orientation,

                "A4",

                "LARGE"
        );
    }

    /* ==========================================
       ADVANCED PDF CONVERSION
       ========================================== */

    public byte[] convertImagesToPdf(

            List<MultipartFile> images,

            String orientation,

            String pageSize,

            String margin

    ) throws IOException {

        ConversionOptions options =
                new ConversionOptions(

                        parseOrientation(orientation),

                        parsePageSize(pageSize),

                        parseMargin(margin)
                );

        return convertImagesToPdf(
                images,
                options
        );
    }

    /* ==========================================
       MAIN PDF GENERATION ENGINE
       ========================================== */

    public byte[] convertImagesToPdf(

            List<MultipartFile> images,

            ConversionOptions options

    ) throws IOException {

        validateInput(images, options);

        long startedAt = System.nanoTime();

        float margin = resolveMargin(
                options.margin()
        );

        try (

                PDDocument document =
                        new PDDocument();

                ByteArrayOutputStream output =
                        new ByteArrayOutputStream()

        ) {

            for (int index = 0;
                 index < images.size();
                 index++) {

                checkInterrupted();

                MultipartFile file =
                        images.get(index);

                if (file == null || file.isEmpty()) {

                    throw new IllegalArgumentException(

                            "Image at position "
                                    + (index + 1)
                                    + " is empty."
                    );
                }

                addImagePage(

                        document,

                        file,

                        options,

                        margin
                );
            }

            if (document.getNumberOfPages() == 0) {

                throw new IllegalArgumentException(
                        "No valid image pages were generated."
                );
            }

            checkInterrupted();

            /* PDF DOCUMENT METADATA */

            document.getDocumentInformation()
                    .setTitle("DocuMind Image to PDF");

            document.getDocumentInformation()
                    .setCreator("DocuMind");

            document.getDocumentInformation()
                    .setProducer("DocuMind PDF Engine");

            document.save(output);

            byte[] pdfBytes =
                    output.toByteArray();

            long elapsedMs =
                    (System.nanoTime() - startedAt)
                            / 1_000_000;

            log.info(

                    "Image conversion completed: "
                            + "orientation={}, "
                            + "pageSize={}, "
                            + "margin={}, "
                            + "pages={}, "
                            + "outputBytes={}, "
                            + "elapsedMs={}",

                    options.orientation(),

                    options.pageSize(),

                    options.margin(),

                    document.getNumberOfPages(),

                    pdfBytes.length,

                    elapsedMs
            );

            return pdfBytes;
        }
    }

    /* ==========================================
       ADD SINGLE IMAGE PAGE
       ========================================== */

    private void addImagePage(

            PDDocument document,

            MultipartFile file,

            ConversionOptions options,

            float margin

    ) throws IOException {

        String fileName =
                file.getOriginalFilename();

        if (fileName == null || fileName.isBlank()) {

            fileName = "uploaded-image";
        }

        PDImageXObject image;

        try {

            image = PDImageXObject.createFromByteArray(

                    document,

                    file.getBytes(),

                    fileName
            );

        } catch (
                IOException |
                IllegalArgumentException exception
        ) {

            throw new IllegalArgumentException(

                    "Unable to decode uploaded image: "
                            + fileName,

                    exception
            );
        }

        int imageWidth = image.getWidth();

        int imageHeight = image.getHeight();

        if (imageWidth <= 0 || imageHeight <= 0) {

            throw new IllegalArgumentException(
                    "Invalid image dimensions."
            );
        }

        /* RESOLVE PAGE DIMENSIONS */

        PDRectangle pageSize =
                resolvePageRectangle(

                        options.pageSize(),

                        options.orientation(),

                        imageWidth,

                        imageHeight,

                        margin
                );

        PDPage page = new PDPage(pageSize);

        document.addPage(page);

        float pageWidth =
                page.getMediaBox().getWidth();

        float pageHeight =
                page.getMediaBox().getHeight();

        /* AVAILABLE DRAWING AREA */

        float availableWidth =
                pageWidth - (2f * margin);

        float availableHeight =
                pageHeight - (2f * margin);

        if (availableWidth <= 0
                || availableHeight <= 0) {

            throw new IllegalArgumentException(
                    "Selected margin is too large "
                            + "for the selected page size."
            );
        }

        /* ======================================
           ASPECT-RATIO-PRESERVING IMAGE SCALING
           ====================================== */

        float widthScale =
                availableWidth / imageWidth;

        float heightScale =
                availableHeight / imageHeight;

        float scale = Math.min(

                widthScale,

                heightScale
        );

        if (!Float.isFinite(scale) || scale <= 0) {

            throw new IllegalArgumentException(
                    "Unable to calculate image scaling."
            );
        }

        float drawWidth =
                imageWidth * scale;

        float drawHeight =
                imageHeight * scale;

        /* CENTER IMAGE ON PAGE */

        float x =
                (pageWidth - drawWidth) / 2f;

        float y =
                (pageHeight - drawHeight) / 2f;

        /* WRITE IMAGE TO PDF */

        try (

                PDPageContentStream contentStream =
                        new PDPageContentStream(
                                document,
                                page
                        )

        ) {

            contentStream.drawImage(

                    image,

                    x,

                    y,

                    drawWidth,

                    drawHeight
            );
        }
    }

    /* ==========================================
       PAGE SIZE RESOLUTION
       ========================================== */

    private PDRectangle resolvePageRectangle(

            PageSize pageSize,

            PageOrientation orientation,

            int imageWidth,

            int imageHeight,

            float margin

    ) {

        if (pageSize == PageSize.FIT) {

            return createFitPage(

                    imageWidth,

                    imageHeight,

                    margin
            );
        }

        PDRectangle standardSize =
                switch (pageSize) {

                    case A4 -> PDRectangle.A4;

                    case A3 -> PDRectangle.A3;

                    case A5 -> PDRectangle.A5;

                    case LETTER -> PDRectangle.LETTER;

                    case LEGAL -> PDRectangle.LEGAL;

                    case FIT ->
                            throw new IllegalStateException(
                                    "FIT page size must be "
                                            + "resolved separately."
                            );
                };

        float shortSide = Math.min(

                standardSize.getWidth(),

                standardSize.getHeight()
        );

        float longSide = Math.max(

                standardSize.getWidth(),

                standardSize.getHeight()
        );

        if (orientation == PageOrientation.LANDSCAPE) {

            return new PDRectangle(

                    longSide,

                    shortSide
            );
        }

        return new PDRectangle(

                shortSide,

                longSide
        );
    }

    /* ==========================================
       FIT PAGE TO IMAGE

       Uses the natural image aspect ratio.

       Orientation is automatic for FIT mode.

       Limits the longest content dimension
       to 1440 PDF points.
       ========================================== */

    private PDRectangle createFitPage(

            int imageWidth,

            int imageHeight,

            float margin

    ) {

        float longestSide = Math.max(

                imageWidth,

                imageHeight
        );

        float scale = Math.min(

                1f,

                MAX_FIT_DIMENSION / longestSide
        );

        float width = Math.max(

                1f,

                imageWidth * scale
        );

        float height = Math.max(

                1f,

                imageHeight * scale
        );

        return new PDRectangle(

                width + (2f * margin),

                height + (2f * margin)
        );
    }

    /* ==========================================
       MARGIN RESOLUTION
       ========================================== */

    private float resolveMargin(PageMargin margin) {

        return switch (margin) {

            case NONE -> NO_MARGIN;

            case SMALL -> SMALL_MARGIN;

            case LARGE -> LARGE_MARGIN;
        };
    }

    /* ==========================================
       ORIENTATION VALIDATION
       ========================================== */

    private PageOrientation parseOrientation(

            String value

    ) {

        String normalized = normalizeOption(

                value,

                "PORTRAIT"
        );

        try {

            return PageOrientation.valueOf(
                    normalized
            );

        } catch (IllegalArgumentException exception) {

            throw new IllegalArgumentException(

                    "Orientation must be "
                            + "PORTRAIT or LANDSCAPE."
            );
        }
    }

    /* ==========================================
       PAGE SIZE VALIDATION
       ========================================== */

    private PageSize parsePageSize(String value) {

        String normalized = normalizeOption(

                value,

                "A4"
        );

        try {

            return PageSize.valueOf(normalized);

        } catch (IllegalArgumentException exception) {

            throw new IllegalArgumentException(

                    "Page size must be A4, A3, A5, "
                            + "LETTER, LEGAL or FIT."
            );
        }
    }

    /* ==========================================
       MARGIN VALIDATION
       ========================================== */

    private PageMargin parseMargin(String value) {

        String normalized = normalizeOption(

                value,

                "LARGE"
        );

        try {

            return PageMargin.valueOf(normalized);

        } catch (IllegalArgumentException exception) {

            throw new IllegalArgumentException(

                    "Margin must be NONE, SMALL or LARGE."
            );
        }
    }

    /* ==========================================
       NORMALIZE OPTION VALUES
       ========================================== */

    private String normalizeOption(

            String value,

            String defaultValue

    ) {

        if (value == null || value.isBlank()) {

            return defaultValue;
        }

        return value.trim()
                .toUpperCase(Locale.ROOT);
    }

    /* ==========================================
       INPUT VALIDATION
       ========================================== */

    private void validateInput(

            List<MultipartFile> images,

            ConversionOptions options

    ) {

        if (images == null || images.isEmpty()) {

            throw new IllegalArgumentException(
                    "At least one image is required."
            );
        }

        if (options == null) {

            throw new IllegalArgumentException(
                    "Conversion options are required."
            );
        }
    }

    /* ==========================================
       COOPERATIVE INTERRUPTION
       ========================================== */

    private void checkInterrupted()

            throws IOException {

        if (Thread.currentThread().isInterrupted()) {

            throw new IOException(
                    "PDF conversion was interrupted."
            );
        }
    }

    /* ==========================================
       PDF PAGE COUNT

       Existing public method retained.
       ========================================== */

    public int getPageCount(

            byte[] pdfBytes

    ) throws IOException {

        if (pdfBytes == null || pdfBytes.length == 0) {

            throw new IllegalArgumentException(
                    "PDF content is empty."
            );
        }

        try (

                PDDocument document =
                        Loader.loadPDF(pdfBytes)

        ) {

            return document.getNumberOfPages();
        }
    }

    /* ==========================================
       EXTRACT SELECTED PDF PAGES

       Existing AI analysis functionality retained.
       ========================================== */

    public byte[] extractPageRange(

            byte[] pdfBytes,

            String pageRange

    ) throws IOException {

        if (pdfBytes == null || pdfBytes.length == 0) {

            throw new IllegalArgumentException(
                    "PDF content is empty."
            );
        }

        if (pageRange == null || pageRange.isBlank()) {

            return pdfBytes;
        }

        try (

                PDDocument sourceDoc =
                        Loader.loadPDF(pdfBytes);

                PDDocument targetDoc =
                        new PDDocument();

                ByteArrayOutputStream output =
                        new ByteArrayOutputStream()

        ) {

            int totalPages =
                    sourceDoc.getNumberOfPages();

            Set<Integer> selectedIndices =
                    parsePageIndices(

                            pageRange.trim(),

                            totalPages
                    );

            for (int index : selectedIndices) {

                checkInterrupted();

                PDPage sourcePage =
                        sourceDoc.getPage(index);

                PDPage importedPage =
                        targetDoc.importPage(sourcePage);

                importedPage.setResources(
                        sourcePage.getResources()
                );
            }

            targetDoc.save(output);

            return output.toByteArray();
        }
    }

    /* ==========================================
       PAGE RANGE PARSER
       ========================================== */

    private Set<Integer> parsePageIndices(

            String spec,

            int totalPages

    ) {

        Set<Integer> indices =
                new TreeSet<>();

        String[] tokens =
                spec.split(",", -1);

        for (String rawToken : tokens) {

            String token =
                    rawToken.trim();

            if (token.isEmpty()) {

                throw new IllegalArgumentException(
                        "Invalid empty page range token."
                );
            }

            if (token.contains("-")) {

                String[] bounds =
                        token.split("-", -1);

                if (bounds.length != 2) {

                    throw new IllegalArgumentException(

                            "Invalid page range: "
                                    + token
                    );
                }

                int start =
                        parsePageNumber(bounds[0]);

                int end =
                        parsePageNumber(bounds[1]);

                if (start < 1
                        || end > totalPages
                        || start > end) {

                    throw new IllegalArgumentException(

                            "Page range out of bounds: "
                                    + token
                                    + ". PDF contains "
                                    + totalPages
                                    + " pages."
                    );
                }

                for (int page = start;
                     page <= end;
                     page++) {

                    indices.add(page - 1);
                }

            } else {

                int pageNumber =
                        parsePageNumber(token);

                if (pageNumber < 1
                        || pageNumber > totalPages) {

                    throw new IllegalArgumentException(

                            "Page number "
                                    + pageNumber
                                    + " is out of bounds."
                    );
                }

                indices.add(pageNumber - 1);
            }
        }

        if (indices.isEmpty()) {

            throw new IllegalArgumentException(
                    "No valid pages were selected."
            );
        }

        return indices;
    }

    /* ==========================================
       PAGE NUMBER PARSER
       ========================================== */

    private int parsePageNumber(String value) {

        try {

            return Integer.parseInt(
                    value.trim()
            );

        } catch (NumberFormatException exception) {

            throw new IllegalArgumentException(

                    "Invalid page number: "
                            + value
            );
        }
    }
}