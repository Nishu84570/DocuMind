package documind.controller;

import documind.service.DocumentHistoryService;
import documind.service.FileValidationService;
import documind.service.ImageToPdfService;

import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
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
public class ImageConversionController {

    /* ==========================================
       SERVICE DEPENDENCIES
       ========================================== */

    private final ImageToPdfService imageToPdfService;

    private final DocumentHistoryService documentHistoryService;

    private final FileValidationService fileValidationService;

    /* ==========================================
       ADVANCED IMAGE TO PDF CONVERSION
       ========================================== */

    @PostMapping(

            value = "/from-images",

            consumes = MediaType.MULTIPART_FORM_DATA_VALUE,

            produces = MediaType.APPLICATION_PDF_VALUE
    )
    public ResponseEntity<byte[]> createPdfFromImages(

            @RequestParam("images")
            List<MultipartFile> images,

            @RequestParam(

                    value = "orientation",

                    defaultValue = "PORTRAIT"
            )
            String orientation,

            @RequestParam(

                    value = "pageSize",

                    defaultValue = "A4"
            )
            String pageSize,

            @RequestParam(

                    value = "margin",

                    defaultValue = "LARGE"
            )
            String margin

    ) throws IOException {

        /* ======================================
           VALIDATE UPLOADED IMAGES
           ====================================== */

        fileValidationService.validateImages(
                images
        );

        /* ======================================
           GENERATE PDF WITH SELECTED SETTINGS
           ====================================== */

        byte[] pdfBytes =
                imageToPdfService.convertImagesToPdf(

                        images,

                        orientation,

                        pageSize,

                        margin
                );

        /* ======================================
           VERIFY GENERATED PAGE COUNT
           ====================================== */

        int pages =
                imageToPdfService.getPageCount(
                        pdfBytes
                );

        /* ======================================
           COLLECT SOURCE FILE NAMES
           ====================================== */

        String sourceNames = images.stream()

                .map(MultipartFile::getOriginalFilename)

                .filter(name ->

                        name != null
                                && !name.isBlank()
                )

                .limit(5)

                .reduce((first, second) ->

                        first + ", " + second
                )

                .orElse("uploaded-images");

        /* ======================================
           SAVE DOCUMENT HISTORY
           ====================================== */

        documentHistoryService.saveRecord(

                "IMAGE_TO_PDF",

                sourceNames,

                pages,

                pdfBytes.length,

                null,

                null,

                null
        );

        /* ======================================
           RETURN GENERATED PDF
           ====================================== */

        return ResponseEntity.ok()

                .header(

                        HttpHeaders.CONTENT_DISPOSITION,

                        "attachment; "
                                + "filename=\"documind-output.pdf\""
                )

                .header(

                        "X-Content-Type-Options",

                        "nosniff"
                )

                .cacheControl(
                        CacheControl.noStore()
                )

                .contentType(
                        MediaType.APPLICATION_PDF
                )

                .contentLength(
                        pdfBytes.length
                )

                .body(pdfBytes);
    }
}