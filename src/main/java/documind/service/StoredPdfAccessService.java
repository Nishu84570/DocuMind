package documind.service;

import documind.config.PdfUploadLimits;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class StoredPdfAccessService {

    /* ==========================================
       CONFIGURATION
       ========================================== */

    private static final long MAX_PDF_SIZE = PdfUploadLimits.MAX_BYTES;

    private static final int MAX_CONCURRENT_INSPECTIONS = 2;

    private final Semaphore inspectionSlots =
            new Semaphore(
                    MAX_CONCURRENT_INSPECTIONS,
                    true
            );

    /* ==========================================
       DEPENDENCIES
       ========================================== */

    private final DocumentStorageService
            documentStorageService;

    /* ==========================================
       STORED PDF METADATA
       ========================================== */

    public record StoredPdfMetadata(

            String documentId,

            long fileSizeBytes,

            int pageCount,

            boolean encrypted,

            boolean textExtractionAllowed,

            long inspectionTimeMs

    ) {}

    /* ==========================================
       AUTHENTICATED DOCUMENT ACCESS
       ========================================== */

    public Path resolveDocument(
            String documentId
    ) throws IOException {

        validateDocumentId(documentId);

        /*
         * Always resolve through the existing
         * authenticated storage service.
         *
         * Never accept a filesystem path
         * directly from the client.
         */

        if (!documentStorageService.exists(documentId)) {

            throw new ResponseStatusException(

                    HttpStatus.NOT_FOUND,

                    "Document not found."
            );
        }

        Path documentPath =
                documentStorageService.getDocumentPath(
                        documentId
                );

        long fileSize = Files.size(documentPath);

        validateFileSize(fileSize);

        return documentPath;
    }

    /* ==========================================
       DOCUMENT INSPECTION
       ========================================== */

    public StoredPdfMetadata inspect(
            String documentId
    ) throws IOException {

        long startedAt = System.nanoTime();

        Path documentPath =
                resolveDocument(documentId);

        boolean acquired = false;

        try {

            acquired = inspectionSlots.tryAcquire(
                    5,
                    TimeUnit.SECONDS
            );

            if (!acquired) {

                throw new ResponseStatusException(

                        HttpStatus.TOO_MANY_REQUESTS,

                        "Document inspection is busy. "
                                + "Please try again."
                );
            }

            long fileSize =
                    Files.size(documentPath);

            validateFileSize(fileSize);

            /*
             * File-based loading.
             *
             * Do not use Files.readAllBytes().
             * Do not allocate the entire PDF in a byte array.
             */

            try (

                    PDDocument document =
                            Loader.loadPDF(
                                    documentPath.toFile()
                            )

            ) {

                int pageCount =
                        document.getNumberOfPages();

                if (pageCount <= 0) {

                    throw new ResponseStatusException(

                            HttpStatus.UNPROCESSABLE_ENTITY,

                            "PDF contains no pages."
                    );
                }

                boolean encrypted =
                        document.isEncrypted();

                boolean extractionAllowed =
                        document
                                .getCurrentAccessPermission()
                                .canExtractContent();

                long duration =
                        elapsedMillis(startedAt);

                log.info(

                        "Stored PDF inspection completed. "
                                + "Bytes: {}, "
                                + "Pages: {}, "
                                + "Encrypted: {}, "
                                + "Extraction allowed: {}, "
                                + "Duration: {} ms",

                        fileSize,

                        pageCount,

                        encrypted,

                        extractionAllowed,

                        duration
                );

                return new StoredPdfMetadata(

                        documentId,

                        fileSize,

                        pageCount,

                        encrypted,

                        extractionAllowed,

                        duration
                );
            }

        } catch (InvalidPasswordException exception) {

            throw new ResponseStatusException(

                    HttpStatus.UNPROCESSABLE_ENTITY,

                    "Password-protected PDFs are "
                            + "not currently supported."
            );

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw new IOException(

                    "Document inspection interrupted.",

                    exception
            );

        } finally {

            if (acquired) {

                inspectionSlots.release();
            }
        }
    }

    /* ==========================================
       DOCUMENT ID VALIDATION
       ========================================== */

    private void validateDocumentId(
            String documentId
    ) {

        if (documentId == null

                || !documentId.matches("[a-f0-9]{64}")) {

            throw new ResponseStatusException(

                    HttpStatus.BAD_REQUEST,

                    "Invalid document identifier."
            );
        }
    }

    /* ==========================================
       FILE SIZE VALIDATION
       ========================================== */

    private void validateFileSize(
            long fileSize
    ) {

        if (fileSize < 5) {

            throw new ResponseStatusException(

                    HttpStatus.UNPROCESSABLE_ENTITY,

                    "Stored PDF is empty or invalid."
            );
        }

        if (fileSize > MAX_PDF_SIZE) {

            throw new ResponseStatusException(

                    HttpStatus.PAYLOAD_TOO_LARGE,

                    "PDF exceeds the " + PdfUploadLimits.LABEL + " limit."
            );
        }
    }

    /* ==========================================
       PERFORMANCE UTILITY
       ========================================== */

    private long elapsedMillis(
            long startedAt
    ) {

        return TimeUnit.NANOSECONDS.toMillis(

                System.nanoTime() - startedAt
        );
    }
}