package documind.service;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;


class LargePdfTextExtractionServiceTest {

    private static final String DOCUMENT_ID =
            "a".repeat(64);

    private static final String BINARY_SEARCH_TEXT =
            "Binary Search requires sorted arrays.";

    private static final String BACKTRACKING_TEXT =
            "Backtracking follows choose explore and undo.";

    private static final String POSTGRESQL_TEXT =
            "PostgreSQL supports GIN indexes.";

    private static final String PROJECT_TEXT =
            "Project NOVA913 launches in 2048 with 29 engineers.";

    @TempDir
    Path tempDirectory;

    private Path pdfPath;

    private StoredPdfAccessService storedPdfAccessService;

    private LargePdfTextExtractionService extractionService;


    // ==========================================
    // TEST FIXTURE
    // ==========================================

    @BeforeEach
    void setUp() throws IOException {

        pdfPath = tempDirectory.resolve(
                "single-pass-regression.pdf"
        );

        try (PDDocument document = new PDDocument()) {

            addBlankPage(document);

            addTextPage(
                    document,
                    BINARY_SEARCH_TEXT
            );

            addBlankPage(document);

            addTextPage(
                    document,
                    BACKTRACKING_TEXT
            );

            addTextPage(
                    document,
                    POSTGRESQL_TEXT
            );

            addBlankPage(document);

            addTextPage(
                    document,
                    PROJECT_TEXT
            );

            addBlankPage(document);

            document.save(pdfPath.toFile());
        }

        storedPdfAccessService =
                mock(StoredPdfAccessService.class);

        when(
                storedPdfAccessService.resolveDocument(
                        DOCUMENT_ID
                )
        ).thenReturn(pdfPath);

        extractionService =
                new LargePdfTextExtractionService(
                        storedPdfAccessService
                );
    }


    // ==========================================
    // PDF GENERATION HELPERS
    // ==========================================

    private void addBlankPage(
            PDDocument document
    ) {

        document.addPage(new PDPage());
    }


    private void addTextPage(
            PDDocument document,
            String text
    ) throws IOException {

        PDPage page = new PDPage();

        document.addPage(page);

        try (
                PDPageContentStream stream =
                        new PDPageContentStream(
                                document,
                                page
                        )
        ) {

            stream.beginText();

            stream.setFont(
                    new PDType1Font(
                            Standard14Fonts.FontName.HELVETICA
                    ),
                    12
            );

            stream.newLineAtOffset(50, 700);

            stream.showText(text);

            stream.endText();
        }
    }


    private List<LargePdfTextExtractionService.ExtractedPage>
    extractPages() throws IOException {

        List<LargePdfTextExtractionService.ExtractedPage>
                pages = new ArrayList<>();

        extractionService.extract(
                DOCUMENT_ID,
                pages::add,
                null
        );

        return pages;
    }


    // ==========================================
    // TEST 01 - TOTAL PAGE COUNT
    // ==========================================

    @Test
    void shouldExtractAllEightPages()
            throws IOException {

        var pages = extractPages();

        assertEquals(8, pages.size());
    }


    // ==========================================
    // TEST 02 - ORIGINAL PAGE NUMBERING
    // ==========================================

    @Test
    void shouldPreserveOriginalPageNumbers()
            throws IOException {

        var pages = extractPages();

        for (int i = 0; i < pages.size(); i++) {

            assertEquals(
                    i + 1,
                    pages.get(i).pageNumber()
            );
        }
    }


    // ==========================================
    // TEST 03 - LEADING BLANK PAGE
    // ==========================================

    @Test
    void shouldPreserveLeadingBlankPage()
            throws IOException {

        var page = extractPages().get(0);

        assertEquals(1, page.pageNumber());

        assertEquals("", page.text());

        assertEquals(0, page.characterCount());

        assertFalse(page.hasMeaningfulText());
    }


    // ==========================================
    // TEST 04 - INTERMEDIATE BLANK PAGES
    // ==========================================

    @Test
    void shouldPreserveIntermediateBlankPages()
            throws IOException {

        var pages = extractPages();

        for (int pageNumber : List.of(3, 6)) {

            var page = pages.get(pageNumber - 1);

            assertEquals(
                    pageNumber,
                    page.pageNumber()
            );

            assertTrue(page.text().isEmpty());

            assertEquals(0, page.characterCount());

            assertFalse(page.hasMeaningfulText());
        }
    }


    // ==========================================
    // TEST 05 - TRAILING BLANK PAGE
    // ==========================================

    @Test
    void shouldPreserveTrailingBlankPage()
            throws IOException {

        var page = extractPages().get(7);

        assertEquals(8, page.pageNumber());

        assertEquals("", page.text());

        assertEquals(0, page.characterCount());

        assertFalse(page.hasMeaningfulText());
    }


    // ==========================================
    // TEST 06 - EXACT TEXT EXTRACTION
    // ==========================================

    @Test
    void shouldExtractExactTextFromCorrectPages()
            throws IOException {

        var pages = extractPages();

        assertEquals(
                BINARY_SEARCH_TEXT,
                pages.get(1).text()
        );

        assertEquals(
                BACKTRACKING_TEXT,
                pages.get(3).text()
        );

        assertEquals(
                POSTGRESQL_TEXT,
                pages.get(4).text()
        );

        assertEquals(
                PROJECT_TEXT,
                pages.get(6).text()
        );
    }


    // ==========================================
    // TEST 07 - NO TEXT LEAKAGE BETWEEN PAGES
    // ==========================================

    @Test
    void shouldNotMixTextBetweenPages()
            throws IOException {

        var pages = extractPages();

        assertFalse(
                pages.get(1).text().contains("PostgreSQL")
        );

        assertFalse(
                pages.get(3).text().contains("Binary Search")
        );

        assertFalse(
                pages.get(4).text().contains("Backtracking")
        );

        assertFalse(
                pages.get(6).text().contains("PostgreSQL")
        );
    }


    // ==========================================
    // TEST 08 - MEANINGFUL TEXT DETECTION
    // ==========================================

    @Test
    void shouldIdentifyMeaningfulTextPages()
            throws IOException {

        var pages = extractPages();

        for (int pageNumber : List.of(2, 4, 5, 7)) {

            assertTrue(
                    pages.get(pageNumber - 1)
                            .hasMeaningfulText()
            );
        }

        for (int pageNumber : List.of(1, 3, 6, 8)) {

            assertFalse(
                    pages.get(pageNumber - 1)
                            .hasMeaningfulText()
            );
        }
    }


    // ==========================================
    // TEST 09 - CHARACTER COUNT ACCURACY
    // ==========================================

    @Test
    void shouldReportAccurateCharacterCounts()
            throws IOException {

        var pages = extractPages();

        for (var page : pages) {

            assertEquals(
                    page.text().length(),
                    page.characterCount()
            );
        }
    }


    // ==========================================
    // TEST 10 - EXTRACTION RESULT COUNTERS
    // ==========================================

    @Test
    void shouldReturnCorrectExtractionCounters()
            throws IOException {

        List<LargePdfTextExtractionService.ExtractedPage>
                pages = new ArrayList<>();

        var result = extractionService.extract(
                DOCUMENT_ID,
                pages::add,
                null
        );

        long expectedCharacters = pages.stream()
                .mapToLong(
                        LargePdfTextExtractionService
                                .ExtractedPage::characterCount
                )
                .sum();

        assertEquals(
                DOCUMENT_ID,
                result.documentId()
        );

        assertEquals(
                Files.size(pdfPath),
                result.fileSizeBytes()
        );

        assertEquals(8, result.totalPages());

        assertEquals(4, result.pagesWithText());

        assertEquals(4, result.pagesWithoutText());

        assertEquals(
                expectedCharacters,
                result.extractedCharacters()
        );

        assertTrue(result.hasSearchableText());

        assertTrue(result.extractionTimeMs() >= 0);
    }


    // ==========================================
    // TEST 11 - PROGRESS REPORTING
    // ==========================================

    @Test
    void shouldReportMonotonicProgress()
            throws IOException {

        List<LargePdfTextExtractionService.ExtractionProgress>
                progressEvents = new ArrayList<>();

        extractionService.extract(
                DOCUMENT_ID,
                page -> {},
                progressEvents::add
        );

        assertEquals(9, progressEvents.size());

        assertEquals(
                0,
                progressEvents.get(0).processedPages()
        );

        assertEquals(
                0.0,
                progressEvents.get(0).progressPercentage(),
                0.001
        );

        for (int i = 1; i < progressEvents.size(); i++) {

            var previous = progressEvents.get(i - 1);

            var current = progressEvents.get(i);

            assertEquals(i, current.processedPages());

            assertEquals(8, current.totalPages());

            assertTrue(
                    current.progressPercentage()
                            >= previous.progressPercentage()
            );

            assertTrue(
                    current.extractedCharacters()
                            >= previous.extractedCharacters()
            );

            assertTrue(
                    current.elapsedTimeMs()
                            >= previous.elapsedTimeMs()
            );
        }

        var last = progressEvents.get(8);

        assertEquals(8, last.processedPages());

        assertEquals(4, last.pagesWithText());

        assertEquals(
                100.0,
                last.progressPercentage(),
                0.001
        );
    }


    // ==========================================
    // TEST 12 - DETERMINISTIC EXTRACTION
    // ==========================================

    @Test
    void shouldProduceDeterministicResults()
            throws IOException {

        var first = extractPages();

        var second = extractPages();

        assertEquals(first, second);
    }


    // ==========================================
    // TEST 13 - NULL CONSUMER VALIDATION
    // ==========================================

    @Test
    void shouldRejectNullPageConsumer() {

        assertThrows(
                IllegalArgumentException.class,

                () -> extractionService.extract(
                        DOCUMENT_ID,
                        null,
                        null
                )
        );
    }


    // ==========================================
    // TEST 14 - CALLBACK FAILURE PROPAGATION
    // ==========================================

    @Test
    void shouldPropagatePageConsumerFailure() {

        IOException exception = assertThrows(

                IOException.class,

                () -> extractionService.extract(

                        DOCUMENT_ID,

                        page -> {

                            if (page.pageNumber() == 2) {

                                throw new IOException(
                                        "Simulated consumer failure"
                                );
                            }
                        },

                        null
                )
        );

        assertEquals(
                "Simulated consumer failure",
                exception.getMessage()
        );
    }


    // ==========================================
    // TEST 15 - RECOVERY AFTER CALLBACK FAILURE
    // ==========================================

    @Test
    void shouldRecoverAfterConsumerFailure()
            throws IOException {

        // Fail twice to detect leaked extraction permits.

        for (int i = 0; i < 2; i++) {

            assertThrows(

                    IOException.class,

                    () -> extractionService.extract(

                            DOCUMENT_ID,

                            page -> {

                                throw new IOException(
                                        "Intentional failure"
                                );
                            },

                            null
                    )
            );
        }

        var pages = extractPages();

        assertEquals(8, pages.size());

        assertEquals(
                PROJECT_TEXT,
                pages.get(6).text()
        );
    }


    // ==========================================
    // TEST 16 - COOPERATIVE CANCELLATION
    // ==========================================

    @Test
    void shouldStopWhenThreadIsInterrupted() {

        try {

            assertThrows(

                    IOException.class,

                    () -> extractionService.extract(

                            DOCUMENT_ID,

                            page -> {

                                if (page.pageNumber() == 2) {

                                    Thread.currentThread()
                                            .interrupt();
                                }
                            },

                            null
                    )
            );

            assertTrue(
                    Thread.currentThread().isInterrupted()
            );

        } finally {

            // Clear interrupt flag for other JUnit tests.

            Thread.interrupted();
        }
    }


    // ==========================================
    // TEST 17 - ALL BLANK PDF
    // ==========================================

    @Test
    void shouldHandleEntirelyBlankDocument()
            throws IOException {

        Path blankPdf = tempDirectory.resolve(
                "all-blank.pdf"
        );

        try (PDDocument document = new PDDocument()) {

            for (int i = 0; i < 5; i++) {

                addBlankPage(document);
            }

            document.save(blankPdf.toFile());
        }

        when(
                storedPdfAccessService.resolveDocument(
                        DOCUMENT_ID
                )
        ).thenReturn(blankPdf);

        List<LargePdfTextExtractionService.ExtractedPage>
                pages = new ArrayList<>();

        var result = extractionService.extract(
                DOCUMENT_ID,
                pages::add,
                null
        );

        assertEquals(5, pages.size());

        assertEquals(5, result.totalPages());

        assertEquals(0, result.pagesWithText());

        assertEquals(5, result.pagesWithoutText());

        assertEquals(0, result.extractedCharacters());

        assertFalse(result.hasSearchableText());

        for (int i = 0; i < pages.size(); i++) {

            assertEquals(
                    i + 1,
                    pages.get(i).pageNumber()
            );

            assertEquals(
                    "",
                    pages.get(i).text()
            );
        }
    }


    // ==========================================
    // TEST 18 - BLANK PAGE WITH CONTENT STREAM
    // ==========================================

    @Test
    void shouldHandleEmptyContentStream()
            throws IOException {

        Path emptyStreamPdf = tempDirectory.resolve(
                "empty-content-stream.pdf"
        );

        try (PDDocument document = new PDDocument()) {

            addTextPage(
                    document,
                    BINARY_SEARCH_TEXT
            );

            PDPage emptyPage = new PDPage();

            document.addPage(emptyPage);

            try (
                    PDPageContentStream stream =
                            new PDPageContentStream(
                                    document,
                                    emptyPage
                            )
            ) {

                stream.beginText();

                stream.endText();
            }

            addTextPage(
                    document,
                    PROJECT_TEXT
            );

            document.save(emptyStreamPdf.toFile());
        }

        when(
                storedPdfAccessService.resolveDocument(
                        DOCUMENT_ID
                )
        ).thenReturn(emptyStreamPdf);

        var pages = extractPages();

        assertEquals(3, pages.size());

        assertEquals(
                BINARY_SEARCH_TEXT,
                pages.get(0).text()
        );

        assertEquals("", pages.get(1).text());

        assertFalse(
                pages.get(1).hasMeaningfulText()
        );

        assertEquals(
                PROJECT_TEXT,
                pages.get(2).text()
        );
    }
}