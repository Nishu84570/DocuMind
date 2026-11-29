package documind.controller;

import documind.service.StoredPdfAccessService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRange;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.OutputStream;

import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import java.util.List;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/pdf/documents")
public class DocumentPreviewController {

    /* ==========================================
       CONFIGURATION
       ========================================== */

    private static final int STREAM_BUFFER_SIZE =
            256 * 1024;

    private static final int MAX_CONCURRENT_PREVIEWS =
            8;

    private static final int MAX_RANGE_HEADER_LENGTH =
            256;

    /* ==========================================
       DEPENDENCIES
       ========================================== */

    private final StoredPdfAccessService
            storedPdfAccessService;

    /* ==========================================
       CONCURRENCY PROTECTION
       ========================================== */

    private final Semaphore previewSlots =
            new Semaphore(
                    MAX_CONCURRENT_PREVIEWS,
                    true
            );

    /* ==========================================
       BYTE RANGE MODEL
       ========================================== */

    private record ByteRange(

            long start,

            long end,

            boolean partial

    ) {

        long length() {

            return end - start + 1;
        }
    }

    /* ==========================================
       AUTHENTICATED PDF PREVIEW

       GET  /api/pdf/documents/{documentId}/preview
       HEAD /api/pdf/documents/{documentId}/preview
       ========================================== */

    @RequestMapping(

            value = "/{documentId}/preview",

            method = {

                    RequestMethod.GET,

                    RequestMethod.HEAD
            },

            produces = MediaType.APPLICATION_PDF_VALUE
    )
    public void previewDocument(

            @PathVariable("documentId")
            String documentId,

            HttpServletRequest request,

            HttpServletResponse response

    ) throws IOException {

        long startedAt =
                System.nanoTime();

        boolean slotAcquired = false;

        long streamedBytes = 0;

        /* ======================================
           STEP 1: RESOLVE AUTHENTICATED PDF

           Existing service validates:
           - Document ID
           - Authenticated ownership
           - Stored document existence
           - Supported file size
           ====================================== */

        Path documentPath =
                storedPdfAccessService.resolveDocument(
                        documentId
                );

        boolean headRequest =
                "HEAD".equalsIgnoreCase(
                        request.getMethod()
                );

        try {

            /* ==================================
               STEP 2: ACQUIRE PREVIEW SLOT
               ================================== */

            slotAcquired =
                    previewSlots.tryAcquire(

                            5,

                            TimeUnit.SECONDS
                    );

            if (!slotAcquired) {

                throw new ResponseStatusException(

                        HttpStatus.TOO_MANY_REQUESTS,

                        "PDF preview is busy. "
                                + "Please try again."
                );
            }

            checkInterrupted();

            /* ==================================
               STEP 3: OPEN DISK FILE CHANNEL
               ================================== */

            try (

                    FileChannel channel =
                            FileChannel.open(

                                    documentPath,

                                    StandardOpenOption.READ
                            )

            ) {

                long fileSize =
                        channel.size();

                if (fileSize <= 0) {

                    throw new ResponseStatusException(

                            HttpStatus.UNPROCESSABLE_ENTITY,

                            "Stored PDF is empty."
                    );
                }

                /* ==============================
                   STEP 4: PARSE HTTP RANGE

                   HEAD returns full file metadata
                   without sending a response body.
                   ============================== */

                String rangeHeader =

                        headRequest

                                ? null

                                : request.getHeader(
                                        HttpHeaders.RANGE
                                );

                ByteRange byteRange;

                try {

                    byteRange =
                            resolveByteRange(

                                    rangeHeader,

                                    fileSize
                            );

                } catch (IllegalArgumentException exception) {

                    writeRangeNotSatisfiable(

                            response,

                            fileSize
                    );

                    return;
                }

                /* ==============================
                   STEP 5: CONFIGURE HTTP HEADERS
                   ============================== */

                configureResponse(

                        response,

                        documentId,

                        fileSize,

                        byteRange
                );

                /* ==============================
                   STEP 6: HEAD REQUEST

                   No PDF bytes are transmitted.
                   ============================== */

                if (headRequest) {

                    log.debug(

                            "PDF preview HEAD completed. "
                                    + "File size: {} bytes",

                            fileSize
                    );

                    return;
                }

                /* ==============================
                   STEP 7: STREAM REQUESTED REGION
                   ============================== */

                streamedBytes =
                        streamFileRegion(

                                channel,

                                response.getOutputStream(),

                                byteRange
                        );

                response.flushBuffer();

                /* ==============================
                   STEP 8: PERFORMANCE LOGGING
                   ============================== */

                log.info(

                        "PDF preview completed. "
                                + "Partial content: {}, "
                                + "File size: {} bytes, "
                                + "Streamed bytes: {}, "
                                + "Duration: {} ms",

                        byteRange.partial(),

                        fileSize,

                        streamedBytes,

                        elapsedMillis(startedAt)
                );
            }

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw new IOException(

                    "PDF preview interrupted.",

                    exception
            );

        } catch (IOException exception) {

            log.debug(

                    "PDF preview I/O failure. "
                            + "Response committed: {}, "
                            + "Duration: {} ms",

                    response.isCommitted(),

                    elapsedMillis(startedAt)
            );

            /*
             * If streaming already started, do not
             * append JSON errors to the PDF response.
             */

            if (response.isCommitted()) {

                throw exception;
            }

            response.reset();

            throw exception;

        } finally {

            /* ==================================
               ALWAYS RELEASE PREVIEW SLOT
               ================================== */

            if (slotAcquired) {

                previewSlots.release();
            }
        }
    }

    /* ==========================================
       RESOLVE HTTP BYTE RANGE

       Supported formats:

       bytes=0-1048575
       bytes=1048576-
       bytes=-1024

       Multiple ranges are intentionally rejected.
       ========================================== */

    private ByteRange resolveByteRange(

            String rangeHeader,

            long fileSize

    ) {

        if (rangeHeader == null) {

            return new ByteRange(

                    0,

                    fileSize - 1,

                    false
            );
        }

        if (rangeHeader.isBlank()

                || rangeHeader.length()
                > MAX_RANGE_HEADER_LENGTH

                || !rangeHeader.startsWith("bytes=")

                || rangeHeader.contains(",")) {

            throw new IllegalArgumentException(

                    "Invalid or unsupported byte range."
            );
        }

        /* ======================================
           USE SPRING HTTP RANGE PARSER
           ====================================== */

        List<HttpRange> ranges =
                HttpRange.parseRanges(
                        rangeHeader
                );

        if (ranges.size() != 1) {

            throw new IllegalArgumentException(

                    "Exactly one byte range is supported."
            );
        }

        HttpRange range =
                ranges.getFirst();

        long start =
                range.getRangeStart(fileSize);

        long end =
                range.getRangeEnd(fileSize);

        /* ======================================
           VALIDATE RANGE BOUNDARIES
           ====================================== */

        if (start < 0

                || start >= fileSize

                || end < start

                || end >= fileSize) {

            throw new IllegalArgumentException(

                    "Requested range is outside the PDF."
            );
        }

        return new ByteRange(

                start,

                end,

                true
        );
    }

    /* ==========================================
       CONFIGURE PDF RESPONSE
       ========================================== */

    private void configureResponse(

            HttpServletResponse response,

            String documentId,

            long fileSize,

            ByteRange byteRange

    ) {

        response.setBufferSize(
                STREAM_BUFFER_SIZE
        );

        response.setContentType(
                MediaType.APPLICATION_PDF_VALUE
        );

        response.setHeader(

                HttpHeaders.ACCEPT_RANGES,

                "bytes"
        );

        response.setHeader(

                HttpHeaders.CACHE_CONTROL,

                "private, no-store, no-transform"
        );

        response.setHeader(

                "X-Content-Type-Options",

                "nosniff"
        );

        response.setHeader(

                "X-Accel-Buffering",

                "no"
        );

        /* ======================================
           INLINE PDF DISPLAY

           Document ID is already validated
           as a lowercase hexadecimal string.
           ====================================== */

        String safeFileName =

                "document-"

                        + documentId.substring(0, 12)

                        + ".pdf";

        response.setHeader(

                HttpHeaders.CONTENT_DISPOSITION,

                "inline; filename=\""
                        + safeFileName
                        + "\""
        );

        /* ======================================
           PARTIAL CONTENT RESPONSE
           ====================================== */

        if (byteRange.partial()) {

            response.setStatus(

                    HttpStatus.PARTIAL_CONTENT.value()
            );

            response.setHeader(

                    HttpHeaders.CONTENT_RANGE,

                    "bytes "

                            + byteRange.start()

                            + "-"

                            + byteRange.end()

                            + "/"

                            + fileSize
            );

        } else {

            response.setStatus(

                    HttpStatus.OK.value()
            );
        }

        response.setContentLengthLong(

                byteRange.length()
        );
    }

    /* ==========================================
       DISK-BASED FILE REGION STREAMING

       Never load the entire PDF into byte[].

       A reusable 256 KiB buffer is used for
       sequential reads within the requested range.
       ========================================== */

    private long streamFileRegion(

            FileChannel channel,

            OutputStream outputStream,

            ByteRange byteRange

    ) throws IOException {

        channel.position(
                byteRange.start()
        );

        long remaining =
                byteRange.length();

        long totalWritten = 0;

        byte[] buffer =
                new byte[STREAM_BUFFER_SIZE];

        ByteBuffer byteBuffer =
                ByteBuffer.wrap(buffer);

        while (remaining > 0) {

            checkInterrupted();

            int requestedBytes =
                    (int) Math.min(

                            buffer.length,

                            remaining
                    );

            byteBuffer.clear();

            byteBuffer.limit(
                    requestedBytes
            );

            int bytesRead =
                    channel.read(byteBuffer);

            if (bytesRead < 0) {

                throw new IOException(

                        "Unexpected end of stored PDF."
                );
            }

            if (bytesRead == 0) {

                throw new IOException(

                        "Unable to read stored PDF data."
                );
            }

            outputStream.write(

                    buffer,

                    0,

                    bytesRead
            );

            totalWritten += bytesRead;

            remaining -= bytesRead;
        }

        /* ======================================
           VERIFY EXACT BYTE COUNT
           ====================================== */

        if (totalWritten != byteRange.length()) {

            throw new IOException(

                    "PDF preview byte count mismatch."
            );
        }

        return totalWritten;
    }

    /* ==========================================
       HTTP 416 RANGE NOT SATISFIABLE
       ========================================== */

    private void writeRangeNotSatisfiable(

            HttpServletResponse response,

            long fileSize

    ) {

        response.setStatus(

                HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE
                        .value()
        );

        response.setHeader(

                HttpHeaders.CONTENT_RANGE,

                "bytes */" + fileSize
        );

        response.setHeader(

                HttpHeaders.ACCEPT_RANGES,

                "bytes"
        );

        response.setHeader(

                HttpHeaders.CACHE_CONTROL,

                "private, no-store"
        );

        response.setContentLengthLong(0);
    }

    /* ==========================================
       INTERRUPTION CHECK
       ========================================== */

    private void checkInterrupted()
            throws IOException {

        if (Thread.currentThread().isInterrupted()) {

            throw new IOException(

                    "PDF preview cancelled."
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