package documind.controller;

import documind.dto.ConvertAndAnalyzeResponse;
import documind.dto.PdfAnalysisResponse;
import documind.service.DocumentHistoryService;
import documind.service.FileValidationService;
import documind.service.GeminiPdfAnalysisService;
import documind.service.ImageToPdfService;

import lombok.RequiredArgsConstructor;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/api/pdf")
@RequiredArgsConstructor
public class PdfAiController {

    private final ImageToPdfService imageToPdfService;

    private final GeminiPdfAnalysisService
            geminiPdfAnalysisService;

    private final DocumentHistoryService
            documentHistoryService;

    private final FileValidationService
            fileValidationService;

    /* ==========================================
       PDF ANALYSIS
       ========================================== */

    @PostMapping(
            value = "/analyze",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public ResponseEntity<PdfAnalysisResponse>
    analyzeUploadedPdf(

            @RequestParam("file")
            MultipartFile file,

            @RequestParam(
                    value = "prompt",
                    required = false
            )
            String prompt,

            @RequestParam(
                    value = "pageRange",
                    required = false
            )
            String pageRange

    ) throws IOException {

        byte[] rawPdf =
                fileValidationService.validateAndReadPdf(
                        file
                );

        byte[] targetPdf =
                imageToPdfService.extractPageRange(
                        rawPdf,
                        pageRange
                );

        PdfAnalysisResponse response =
                geminiPdfAnalysisService.analyzePdf(
                        targetPdf,
                        prompt
                );

        documentHistoryService.saveRecord(

                "PDF_ANALYSIS",

                file.getOriginalFilename(),

                response.pageCount(),

                targetPdf.length,

                response.modelUsed(),

                prompt,

                response.analysis()
        );

        return ResponseEntity.ok(response);
    }

    /* ==========================================
       LEGACY CONVERT AND ANALYZE
       ========================================== */

    @PostMapping(
            value = "/convert-and-analyze",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public ResponseEntity<ConvertAndAnalyzeResponse>
    convertImagesAndAnalyze(

            @RequestParam("images")
            List<MultipartFile> images,

            @RequestParam(
                    value = "prompt",
                    required = false
            )
            String prompt,

            @RequestParam(
                    value = "pageRange",
                    required = false
            )
            String pageRange

    ) throws IOException {

        fileValidationService.validateImages(images);

        byte[] generatedPdf =
                imageToPdfService.convertImagesToPdf(
                        images
                );

        byte[] targetPdf =
                imageToPdfService.extractPageRange(
                        generatedPdf,
                        pageRange
                );

        PdfAnalysisResponse analysis =
                geminiPdfAnalysisService.analyzePdf(
                        targetPdf,
                        prompt
                );

        String sourceNames = images.stream()

                .map(MultipartFile::getOriginalFilename)

                .filter(
                        name -> name != null
                                && !name.isBlank()
                )

                .limit(5)

                .reduce(
                        (a, b) -> a + ", " + b
                )

                .orElse("uploaded-images");

        documentHistoryService.saveRecord(

                "CONVERT_AND_ANALYZE",

                sourceNames,

                analysis.pageCount(),

                targetPdf.length,

                analysis.modelUsed(),

                prompt,

                analysis.analysis()
        );

        return ResponseEntity.ok(

                new ConvertAndAnalyzeResponse(

                        analysis.modelUsed(),

                        analysis.pageCount(),

                        targetPdf.length,

                        analysis.analysis()
                )
        );
    }
}