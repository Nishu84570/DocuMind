
package documind.service;

import org.junit.jupiter.api.Test;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PdfTextExtractionServiceTest {

    private PdfTextExtractionService createService() {

        return new PdfTextExtractionService(
                true,
                150,
                100,
                150000,
                100,
                33554432L,
                60
        );
    }

    /* ==========================================
       TEST 1: CORRUPTED PDF SAFE FALLBACK
       ========================================== */

    @Test
    void shouldRejectCorruptedPdf() throws Exception {

        printSection("TEST 1 - CORRUPTED PDF");

        byte[] pdfBytes = readCorruptedSample();

        PdfTextExtractionService service =
                createService();

        long startTime = System.nanoTime();

        PdfTextExtractionService.ExtractionResult result =
                service.extract(pdfBytes);

        double elapsedMs =
                (System.nanoTime() - startTime)
                        / 1_000_000.0;

        printResult(result, elapsedMs);

        assertEquals(
                30,
                result.pageCount(),
                "Unexpected PDF page count."
        );

        assertFalse(
                result.suitableForTextMode(),
                "Corrupted PDF must not enter local text mode."
        );

        assertTrue(
                result.shouldUseRemotePdf(),
                "Original PDF fallback must be recommended."
        );

        assertTrue(
                result.text().isEmpty(),
                "Rejected text must not be exposed to AI."
        );

        assertEquals(
                PdfTextExtractionService.DocumentType.MIXED_CONTENT,
                result.documentType()
        );

        assertTrue(
                result.reason().startsWith("Text quality rejected:"),
                "PDF should be rejected for a text quality issue."
        );

        System.out.println(
                "[PASS] CORRUPTED PDF SAFELY REJECTED"
        );
    }

    /* ==========================================
       TEST 2: CLEAN PDF LOCAL TEXT MODE
       ========================================== */

    @Test
    void shouldAcceptCleanTextPdf() throws Exception {

        printSection("TEST 2 - CLEAN TEXT PDF");

        byte[] pdfBytes = createCleanPdf();

        PdfTextExtractionService service =
                createService();

        long startTime = System.nanoTime();

        PdfTextExtractionService.ExtractionResult result =
                service.extract(pdfBytes);

        double elapsedMs =
                (System.nanoTime() - startTime)
                        / 1_000_000.0;

        printResult(result, elapsedMs);

        assertEquals(1, result.pageCount());

        assertEquals(1, result.textRichPages());

        assertTrue(
                result.suitableForTextMode(),
                "Clean text PDF should enter local text mode."
        );

        assertFalse(result.shouldUseRemotePdf());

        assertFalse(result.text().isBlank());

        assertTrue(result.text().contains("Java"));

        assertTrue(result.text().contains("encapsulation"));

        assertTrue(result.text().contains("polymorphism"));

        assertEquals(
                PdfTextExtractionService.DocumentType.TEXT_RICH,
                result.documentType()
        );

        System.out.println(
                "[PASS] CLEAN PDF ACCEPTED"
        );
    }

    /* ==========================================
       TEST 3: REJECTED DOCUMENT METADATA CACHE
       ========================================== */

    @Test
    void shouldCacheRejectedDocumentMetadata()
            throws Exception {

        printSection("TEST 3 - REJECTED DOCUMENT CACHE");

        byte[] pdfBytes = readCorruptedSample();

        PdfTextExtractionService service =
                createService();

        authenticateTestUser("quality-test-user");

        try {

            PdfTextExtractionService.ExtractionResult first =
                    service.extract(pdfBytes);

            PdfTextExtractionService.ExtractionResult second =
                    service.extract(pdfBytes);

            assertFalse(first.cacheHit());

            assertTrue(
                    second.cacheHit(),
                    "Rejected document metadata should be cached."
            );

            assertFalse(first.suitableForTextMode());

            assertFalse(second.suitableForTextMode());

            assertTrue(first.text().isEmpty());

            assertTrue(second.text().isEmpty());

            assertTrue(second.shouldUseRemotePdf());

            assertEquals(
                    first.reason(),
                    second.reason()
            );

            System.out.println(
                    "First extraction: "
                            + first.extractionTimeMs()
                            + " ms"
            );

            System.out.println(
                    "Cached inspection: "
                            + second.extractionTimeMs()
                            + " ms"
            );

            System.out.println(
                    "Cache metrics: "
                            + service.getCacheMetrics()
            );

            assertEquals(
                    1L,
                    service.getCacheMetrics()
                            .get("rejectedDocuments")
            );

            System.out.println(
                    "[PASS] REJECTION METADATA CACHE VERIFIED"
            );

        } finally {

            SecurityContextHolder.clearContext();
        }
    }

    /* ==========================================
       TEST 4: APPROVED TEXT CACHE
       ========================================== */

    @Test
    void shouldCacheApprovedText()
            throws Exception {

        printSection("TEST 4 - APPROVED TEXT CACHE");

        byte[] pdfBytes = createCleanPdf();

        PdfTextExtractionService service =
                createService();

        authenticateTestUser("clean-cache-user");

        try {

            PdfTextExtractionService.ExtractionResult first =
                    service.extract(pdfBytes);

            PdfTextExtractionService.ExtractionResult second =
                    service.extract(pdfBytes);

            assertTrue(first.suitableForTextMode());

            assertTrue(second.suitableForTextMode());

            assertFalse(first.cacheHit());

            assertTrue(second.cacheHit());

            assertEquals(
                    first.text(),
                    second.text()
            );

            assertEquals(
                    1L,
                    service.getCacheMetrics()
                            .get("approvedDocuments")
            );

            System.out.println(
                    "First extraction: "
                            + first.extractionTimeMs()
                            + " ms"
            );

            System.out.println(
                    "Cached extraction: "
                            + second.extractionTimeMs()
                            + " ms"
            );

            System.out.println(
                    "[PASS] APPROVED TEXT CACHE VERIFIED"
            );

        } finally {

            SecurityContextHolder.clearContext();
        }
    }

    /* ==========================================
       TEST 5: USER CACHE ISOLATION
       ========================================== */

    @Test
    void shouldIsolateCacheBetweenUsers()
            throws Exception {

        printSection("TEST 5 - USER CACHE ISOLATION");

        byte[] pdfBytes = createCleanPdf();

        PdfTextExtractionService service =
                createService();

        try {

            authenticateTestUser("user-one");

            PdfTextExtractionService.ExtractionResult first =
                    service.extract(pdfBytes);

            PdfTextExtractionService.ExtractionResult repeated =
                    service.extract(pdfBytes);

            assertFalse(first.cacheHit());

            assertTrue(repeated.cacheHit());

            authenticateTestUser("user-two");

            PdfTextExtractionService.ExtractionResult otherUser =
                    service.extract(pdfBytes);

            assertFalse(
                    otherUser.cacheHit(),
                    "One user must not access another user's cache."
            );

            assertTrue(
                    otherUser.suitableForTextMode()
            );

            System.out.println(
                    "[PASS] USER CACHE ISOLATION VERIFIED"
            );

        } finally {

            SecurityContextHolder.clearContext();
        }
    }

    /* ==========================================
       TEST 6: CACHE INVALIDATION
       ========================================== */

    @Test
    void shouldInvalidateCachedDocument()
            throws Exception {

        printSection("TEST 6 - CACHE INVALIDATION");

        byte[] pdfBytes = createCleanPdf();

        PdfTextExtractionService service =
                createService();

        authenticateTestUser("invalidation-user");

        try {

            service.extract(pdfBytes);

            assertTrue(
                    service.extract(pdfBytes).cacheHit()
            );

            service.invalidate(pdfBytes);

            PdfTextExtractionService.ExtractionResult result =
                    service.extract(pdfBytes);

            assertFalse(
                    result.cacheHit(),
                    "Invalidated document must be extracted again."
            );

            assertTrue(
                    result.suitableForTextMode()
            );

            System.out.println(
                    "[PASS] CACHE INVALIDATION VERIFIED"
            );

        } finally {

            SecurityContextHolder.clearContext();
        }
    }

    /* ==========================================
       TEST 7: INVALID PDF VALIDATION
       ========================================== */

    @Test
    void shouldRejectInvalidPdf() {

        printSection("TEST 7 - INVALID PDF");

        PdfTextExtractionService service =
                createService();

        assertThrows(
                IllegalArgumentException.class,
                () -> service.extract(null)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.extract(new byte[0])
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.extract(
                        new byte[]{1, 2, 3, 4, 5}
                )
        );

        System.out.println(
                "[PASS] INVALID PDF VALIDATION VERIFIED"
        );
    }

    /* ==========================================
       TEST 8: DISABLED EXTRACTION MODE
       ========================================== */

    @Test
    void shouldRespectDisabledExtraction()
            throws Exception {

        printSection("TEST 8 - DISABLED EXTRACTION");

        PdfTextExtractionService service =
                new PdfTextExtractionService(
                        false,
                        150,
                        100,
                        150000,
                        100,
                        33554432L,
                        60
                );

        PdfTextExtractionService.ExtractionResult result =
                service.extract(createCleanPdf());

        assertEquals(
                PdfTextExtractionService.DocumentType.DISABLED,
                result.documentType()
        );

        assertFalse(result.suitableForTextMode());

        assertTrue(result.shouldUseRemotePdf());

        assertTrue(result.text().isEmpty());

        System.out.println(
                "[PASS] DISABLED EXTRACTION VERIFIED"
        );
    }

    /* ==========================================
       GENERATE CORRUPTED TEXT PDF IN MEMORY

       Creates a structurally valid 30-page PDF
       with deliberately unreliable Unicode
       mappings.

       No external PDF or font file required.
       ========================================== */

    private byte[] readCorruptedSample()
            throws Exception {

        try (
                PDDocument document = new PDDocument();

                ByteArrayOutputStream output =
                        new ByteArrayOutputStream()
        ) {

            PDType1Font font = new PDType1Font(
                    Standard14Fonts.FontName.HELVETICA
            );

            /*
             * Custom ToUnicode mapping:
             *
             * ASCII characters retain normal mappings,
             * except uppercase X (0x58), which maps
             * to Unicode replacement character U+FFFD.
             */

            String unicodeCMap = """
                    /CIDInit /ProcSet findresource begin
                    12 dict begin
                    begincmap

                    /CIDSystemInfo
                    << /Registry (Adobe)
                       /Ordering (UCS)
                       /Supplement 0
                    >> def

                    /CMapName /CorruptedTestMapping def
                    /CMapType 2 def

                    1 begincodespacerange
                    <00> <FF>
                    endcodespacerange

                    2 beginbfrange
                    <20> <57> <0020>
                    <59> <7E> <0059>
                    endbfrange

                    1 beginbfchar
                    <58> <FFFD>
                    endbfchar

                    endcmap
                    CMapName currentdict /CMap defineresource pop
                    end
                    end
                    """;

            PDStream unicodeStream =
                    new PDStream(document);

            try (
                    OutputStream cmapOutput =
                            unicodeStream.createOutputStream()
            ) {

                cmapOutput.write(
                        unicodeCMap.getBytes(
                                StandardCharsets.US_ASCII
                        )
                );
            }

            font.getCOSObject().setItem(
                    COSName.TO_UNICODE,
                    unicodeStream.getCOSObject()
            );

            List<String> lines = List.of(

                    "Java supports encapsulation and abstraction.",

                    "Inheritance allows reuse of existing behavior.",

                    "Java supports polymorphism and method overriding.",

                    "Constructors initialize newly created objects.",

                    "Synthetic mapping anomaly: eXtraction.",

                    "Synthetic mapping anomaly: teXt processing.",

                    "Synthetic mapping anomaly: conteXt validation.",

                    "Exception handling improves program reliability."
            );

            for (int pageNumber = 1;
                 pageNumber <= 30;
                 pageNumber++) {

                PDPage page = new PDPage();

                document.addPage(page);

                try (
                        PDPageContentStream content =
                                new PDPageContentStream(
                                        document,
                                        page
                                )
                ) {

                    content.beginText();

                    content.setFont(font, 12);

                    content.setLeading(18);

                    content.newLineAtOffset(50, 700);

                    for (String line : lines) {

                        content.showText(line);

                        content.newLine();
                    }

                    content.endText();
                }
            }

            document.save(output);

            byte[] bytes = output.toByteArray();

            assertTrue(
                    bytes.length > 0,
                    "Generated PDF must not be empty."
            );

            return bytes;
        }
    }

    /* ==========================================
       GENERATE CLEAN PDF IN MEMORY
       ========================================== */

    private byte[] createCleanPdf()
            throws Exception {

        try (
                PDDocument document =
                        new PDDocument();

                ByteArrayOutputStream output =
                        new ByteArrayOutputStream()
        ) {

            PDPage page = new PDPage();

            document.addPage(page);

            try (
                    PDPageContentStream content =
                            new PDPageContentStream(
                                    document,
                                    page
                            )
            ) {

                content.beginText();

                content.setFont(
                        new PDType1Font(
                                Standard14Fonts.FontName.HELVETICA
                        ),
                        12
                );

                content.setLeading(18);

                content.newLineAtOffset(50, 700);

                List<String> lines = List.of(

                        "Java is an object-oriented programming language.",

                        "Java supports encapsulation and abstraction.",

                        "Inheritance allows reuse of existing behavior.",

                        "Java supports polymorphism and method overriding.",

                        "Primitive types represent basic data values.",

                        "Constructors initialize newly created objects.",

                        "Static methods belong to the declaring class.",

                        "Exception handling improves program reliability."
                );

                for (String line : lines) {

                    content.showText(line);

                    content.newLine();
                }

                content.endText();
            }

            document.save(output);

            return output.toByteArray();
        }
    }

    /* ==========================================
       TEST AUTHENTICATION
       ========================================== */

    private void authenticateTestUser(
            String username
    ) {

        SecurityContextHolder.clearContext();

        SecurityContextHolder.getContext()
                .setAuthentication(

                        new UsernamePasswordAuthenticationToken(
                                username,
                                null,
                                List.of()
                        )
                );
    }

    /* ==========================================
       PRINT EXTRACTION RESULT
       ========================================== */

    private void printResult(

            PdfTextExtractionService.ExtractionResult result,

            double elapsedMs

    ) {

        System.out.println(
                "Document type: " + result.documentType()
        );

        System.out.println(
                "Pages: " + result.pageCount()
        );

        System.out.println(
                "Text-rich pages: " + result.textRichPages()
        );

        System.out.println(
                "Extracted characters: " + result.characterCount()
        );

        System.out.println(
                "Returned text length: " + result.text().length()
        );

        System.out.println(
                "Local text suitable: " + result.suitableForTextMode()
        );

        System.out.println(
                "Remote fallback: " + result.shouldUseRemotePdf()
        );

        System.out.println(
                "Cache hit: " + result.cacheHit()
        );

        System.out.println(
                "Reason: " + result.reason()
        );

        System.out.printf(
                "Actual duration: %.2f ms%n",
                elapsedMs
        );
    }

    /* ==========================================
       PRINT SECTION
       ========================================== */

    private void printSection(String title) {

        System.out.println();

        System.out.println(
                "========================================"
        );

        System.out.println(title);

        System.out.println(
                "========================================"
        );
    }
}
