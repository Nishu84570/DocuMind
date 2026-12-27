package documind.service;

import documind.config.PdfUploadLimits;

import lombok.extern.slf4j.Slf4j;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;

import java.nio.charset.StandardCharsets;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import java.util.concurrent.TimeUnit;

@Slf4j
@Service
public class FileValidationService {

    /* ==========================================
       FILE SIZE CONFIGURATION
       ========================================== */

    private static final long KIB = 1024L;

    private static final long MIB = KIB * 1024L;

    // Shared disk-based PDF upload limit
    private static final long MAX_PDF_SIZE = PdfUploadLimits.MAX_BYTES;

    // Protect existing byte-array based services
    private static final long MAX_IN_MEMORY_PDF_SIZE =
            25L * MIB;

    private static final long MAX_IMAGE_SIZE =
            25L * MIB;

    private static final long MAX_TOTAL_IMAGE_SIZE =
            60L * MIB;

    private static final int BUFFER_SIZE =
            256 * 1024;

    private static final int MAX_FILENAME_LENGTH =
            255;

    private static final byte[] PDF_HEADER =
            "%PDF-".getBytes(
                    StandardCharsets.US_ASCII
            );

    private static final Set<String> ALLOWED_IMAGE_TYPES =
            Set.of(
                    "image/jpeg",
                    "image/jpg",
                    "image/png",
                    "image/webp"
            );

    /* ==========================================
       VALIDATED PDF METADATA
       ========================================== */

    public record ValidatedPdf(

            String fileName,

            long sizeBytes,

            String contentType,

            String sha256

    ) {

        public double sizeMiB() {

            return sizeBytes / (1024.0 * 1024.0);
        }
    }

    /* ==========================================
       IMAGE VALIDATION
       ========================================== */

    public void validateImages(
            List<MultipartFile> images
    ) {

        if (images == null || images.isEmpty()) {

            throw new IllegalArgumentException(
                    "At least one image file is required."
            );
        }

        long totalSize = 0;

        for (MultipartFile image : images) {

            if (image == null || image.isEmpty()) {

                throw new IllegalArgumentException(
                        "One of the uploaded image files is empty."
                );
            }

            String fileName = sanitizeFileName(
                    image.getOriginalFilename()
            );

            long imageSize = image.getSize();

            if (imageSize <= 0) {

                throw new IllegalArgumentException(
                        "Invalid image file size."
                );
            }

            if (imageSize > MAX_IMAGE_SIZE) {

                throw new IllegalArgumentException(
                        "Image '" + fileName
                                + "' exceeds the 25 MiB limit."
                );
            }

            String contentType =
                    image.getContentType();

            if (
                    contentType == null

                    || !ALLOWED_IMAGE_TYPES.contains(
                            contentType
                                    .trim()
                                    .toLowerCase(Locale.ROOT)
                    )
            ) {

                throw new IllegalArgumentException(
                        "Unsupported image type for file '"
                                + fileName
                                + "'. Allowed types: JPEG, PNG, WEBP."
                );
            }

            if (
                    imageSize
                            > MAX_TOTAL_IMAGE_SIZE - totalSize
            ) {

                throw new IllegalArgumentException(
                        "Combined image size exceeds 60 MiB."
                );
            }

            totalSize += imageSize;
        }

        log.debug(
                "Image validation completed. "
                        + "Images: {}, Total bytes: {}",

                images.size(),

                totalSize
        );
    }

    /* ==========================================
       MULTIPART PDF VALIDATION
       ========================================== */

    public void validatePdf(
            MultipartFile file
    ) throws IOException {

        long startedAt = System.nanoTime();

        validateMultipartMetadata(file);

        try (
                InputStream input =
                        file.getInputStream()
        ) {

            validatePdfHeader(input);
        }

        log.debug(
                "Streaming PDF validation completed. "
                        + "PDF bytes: {}, Duration: {} ms",

                file.getSize(),

                elapsedMillis(startedAt)
        );
    }

    /* ==========================================
       BACKWARD-COMPATIBLE PDF READER

       Existing AI services still use byte[].

       Keep the 25 MiB memory protection until
       those services migrate to disk storage.
       ========================================== */

    public byte[] validateAndReadPdf(
            MultipartFile file
    ) throws IOException {

        long startedAt = System.nanoTime();

        validateMultipartMetadata(file);

        if (
                file.getSize()
                        > MAX_IN_MEMORY_PDF_SIZE
        ) {

            throw new IllegalArgumentException(
                    "PDF exceeds the 25 MiB limit "
                            + "for the current processing endpoint. "
                            + "Large document storage is required."
            );
        }

        byte[] bytes;

        try (
                InputStream input =
                        file.getInputStream()
        ) {

            bytes = input.readNBytes(
                    (int) MAX_IN_MEMORY_PDF_SIZE + 1
            );
        }

        if (
                bytes.length
                        > MAX_IN_MEMORY_PDF_SIZE
        ) {

            throw new IllegalArgumentException(
                    "PDF exceeds the in-memory processing limit."
            );
        }

        if (bytes.length != file.getSize()) {

            throw new IOException(
                    "Uploaded PDF size does not match "
                            + "the received file size."
            );
        }

        validatePdfHeader(bytes);

        log.debug(
                "In-memory PDF validation completed. "
                        + "PDF bytes: {}, Duration: {} ms",

                bytes.length,

                elapsedMillis(startedAt)
        );

        return bytes;
    }

    /* ==========================================
       STREAMING PDF VALIDATION + FINGERPRINT

       Reads the document using a fixed buffer.

       Does not load the complete PDF into RAM.
       ========================================== */

    public ValidatedPdf validateAndFingerprint(
            MultipartFile file
    ) throws IOException {

        long startedAt = System.nanoTime();

        validateMultipartMetadata(file);

        FingerprintResult result;

        try (
                InputStream input =
                        file.getInputStream()
        ) {

            result = inspectStream(

                    input,

                    file.getSize()
            );
        }

        ValidatedPdf metadata =
                new ValidatedPdf(

                        sanitizeFileName(
                                file.getOriginalFilename()
                        ),

                        result.sizeBytes(),

                        "application/pdf",

                        result.sha256()
                );

        log.info(
                "Streaming PDF fingerprint completed. "
                        + "PDF bytes: {}, Duration: {} ms",

                metadata.sizeBytes(),

                elapsedMillis(startedAt)
        );

        return metadata;
    }

    /* ==========================================
       DISK-BASED PDF VALIDATION

       Intended for server-controlled storage paths.
       Never pass an arbitrary client-supplied path.
       ========================================== */

    public void validateStoredPdf(
            Path path
    ) throws IOException {

        long startedAt = System.nanoTime();

        long fileSize = validateStoredFile(path);

        try (
                InputStream input =
                        Files.newInputStream(
                                path,
                                LinkOption.NOFOLLOW_LINKS
                        )
        ) {

            validatePdfHeader(input);
        }

        log.debug(
                "Stored PDF validation completed. "
                        + "PDF bytes: {}, Duration: {} ms",

                fileSize,

                elapsedMillis(startedAt)
        );
    }

    /* ==========================================
       DISK-BASED VALIDATION + FINGERPRINT
       ========================================== */

    public ValidatedPdf validateAndFingerprint(
            Path path
    ) throws IOException {

        long startedAt = System.nanoTime();

        long fileSize =
                validateStoredFile(path);

        FingerprintResult result;

        try (
                InputStream input =
                        Files.newInputStream(
                                path,
                                LinkOption.NOFOLLOW_LINKS
                        )
        ) {

            result = inspectStream(

                    input,

                    fileSize
            );
        }

        ValidatedPdf metadata =
                new ValidatedPdf(

                        sanitizeFileName(
                                path.getFileName().toString()
                        ),

                        result.sizeBytes(),

                        "application/pdf",

                        result.sha256()
                );

        log.info(
                "Stored PDF fingerprint completed. "
                        + "PDF bytes: {}, Duration: {} ms",

                metadata.sizeBytes(),

                elapsedMillis(startedAt)
        );

        return metadata;
    }

    /* ==========================================
       MULTIPART METADATA VALIDATION
       ========================================== */

    private void validateMultipartMetadata(
            MultipartFile file
    ) {

        if (file == null || file.isEmpty()) {

            throw new IllegalArgumentException(
                    "PDF file is required and cannot be empty."
            );
        }

        validatePdfSize(
                file.getSize()
        );
    }

    /* ==========================================
       STORED FILE VALIDATION
       ========================================== */

    private long validateStoredFile(
            Path path
    ) throws IOException {

        if (path == null) {

            throw new IllegalArgumentException(
                    "PDF storage path is required."
            );
        }

        if (
                !Files.isRegularFile(
                        path,
                        LinkOption.NOFOLLOW_LINKS
                )
        ) {

            throw new IllegalArgumentException(
                    "Stored PDF does not exist "
                            + "or is not a regular file."
            );
        }

        long size = Files.size(path);

        validatePdfSize(size);

        return size;
    }

    /* ==========================================
       PDF SIZE VALIDATION
       ========================================== */

    private void validatePdfSize(
            long size
    ) {

        if (size < PDF_HEADER.length) {

            throw new IllegalArgumentException(
                    "Uploaded file is too small "
                            + "to be a valid PDF."
            );
        }

        if (size > MAX_PDF_SIZE) {

            throw new IllegalArgumentException(
                    "PDF exceeds the maximum " + PdfUploadLimits.LABEL + " file limit."
            );
        }
    }

    /* ==========================================
       STREAMING HEADER VALIDATION
       ========================================== */

    private void validatePdfHeader(
            InputStream input
    ) throws IOException {

        byte[] header =
                input.readNBytes(
                        PDF_HEADER.length
                );

        validatePdfHeader(header);
    }

    /* ==========================================
       BYTE-ARRAY HEADER VALIDATION
       ========================================== */

    private void validatePdfHeader(
            byte[] bytes
    ) {

        if (
                bytes == null

                || bytes.length < PDF_HEADER.length
        ) {

            throw new IllegalArgumentException(
                    "Uploaded file is too small "
                            + "to be a valid PDF."
            );
        }

        for (
                int index = 0;
                index < PDF_HEADER.length;
                index++
        ) {

            if (
                    bytes[index]
                            != PDF_HEADER[index]
            ) {

                throw new IllegalArgumentException(
                        "Uploaded file is not "
                                + "a valid PDF document."
                );
            }
        }
    }

    /* ==========================================
       STREAMING FINGERPRINT ENGINE
       ========================================== */

    private record FingerprintResult(

            long sizeBytes,

            String sha256

    ) {
    }

    private FingerprintResult inspectStream(

            InputStream source,

            long expectedSize

    ) throws IOException {

        MessageDigest digest =
                createSha256Digest();

        BufferedInputStream input =
                new BufferedInputStream(
                        source,
                        BUFFER_SIZE
                );

        byte[] header =
                input.readNBytes(
                        PDF_HEADER.length
                );

        validatePdfHeader(header);

        // Include the PDF header in the hash.
        digest.update(header);

        long totalBytes = header.length;

        byte[] buffer =
                new byte[BUFFER_SIZE];

        int bytesRead;

        while (
                (bytesRead = input.read(buffer))
                        != -1
        ) {

            if (
                    Thread.currentThread()
                            .isInterrupted()
            ) {

                throw new IOException(
                        "PDF fingerprint calculation interrupted."
                );
            }

            if (bytesRead == 0) {

                continue;
            }

            if (
                    bytesRead
                            > MAX_PDF_SIZE - totalBytes
            ) {

                throw new IllegalArgumentException(
                        "PDF exceeds the maximum " + PdfUploadLimits.LABEL + " limit."
                );
            }

            totalBytes += bytesRead;

            digest.update(

                    buffer,

                    0,

                    bytesRead
            );
        }

        if (totalBytes != expectedSize) {

            throw new IOException(
                    "PDF size changed or the file "
                            + "was incompletely received."
            );
        }

        return new FingerprintResult(

                totalBytes,

                HexFormat.of()
                        .formatHex(
                                digest.digest()
                        )
        );
    }

    /* ==========================================
       SHA-256 DIGEST
       ========================================== */

    private MessageDigest createSha256Digest() {

        try {

            return MessageDigest.getInstance(
                    "SHA-256"
            );

        } catch (
                NoSuchAlgorithmException exception
        ) {

            throw new IllegalStateException(
                    "SHA-256 algorithm unavailable.",
                    exception
            );
        }
    }

    /* ==========================================
       SAFE DISPLAY FILENAME

       Do not use this as a storage identifier.
       Storage engine should generate unique IDs.
       ========================================== */

    public String sanitizeFileName(
            String originalName
    ) {

        if (
                originalName == null

                || originalName.isBlank()
        ) {

            return "document";
        }

        String name =
                originalName.replace('\\', '/');

        int lastSlash =
                name.lastIndexOf('/');

        if (lastSlash >= 0) {

            name = name.substring(
                    lastSlash + 1
            );
        }

        name = name.replaceAll(
                "[\\p{Cntrl}\\p{Cf}]",
                ""
        );

        name = name.replaceAll(
                "[<>:\"/\\\\|?*]",
                "_"
        );

        name = name.strip();

        if (
                name.isBlank()

                || ".".equals(name)

                || "..".equals(name)
        ) {

            return "document";
        }

        if (
                name.length()
                        > MAX_FILENAME_LENGTH
        ) {

            int end = MAX_FILENAME_LENGTH;

            if (
                    Character.isHighSurrogate(
                            name.charAt(end - 1)
                    )
            ) {

                end--;
            }

            name = name.substring(0, end);
        }

        return name;
    }

    /* ==========================================
       PUBLIC CONFIGURATION ACCESS
       ========================================== */

    public long getMaxPdfSizeBytes() {

        return MAX_PDF_SIZE;
    }

    public long getMaxInMemoryPdfSizeBytes() {

        return MAX_IN_MEMORY_PDF_SIZE;
    }

    public int getStreamingBufferSize() {

        return BUFFER_SIZE;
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