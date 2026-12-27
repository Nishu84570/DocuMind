package documind.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import java.security.MessageDigest;

import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FileValidationServiceTest {

    private final FileValidationService service =
            new FileValidationService();

    private static final long MIB =
            1024L * 1024L;

    private static final long MAX_PDF_BYTES = 50L * MIB;

    private static final byte[] PDF_BYTES =
            "%PDF-1.7\nTest document\n%%EOF"
                    .getBytes(StandardCharsets.US_ASCII);

    @TempDir
    Path tempDirectory;

    private MockMultipartFile createPdf() {

        return new MockMultipartFile(
                "file",
                "sample.pdf",
                "application/pdf",
                PDF_BYTES
        );
    }

    /* ==========================================
       TEST 1: VALID PDF
       ========================================== */

    @Test
    void shouldAcceptValidPdfHeader() {

        assertDoesNotThrow(
                () -> service.validatePdf(createPdf())
        );
    }

    /* ==========================================
       TEST 2: EMPTY PDF
       ========================================== */

    @Test
    void shouldRejectEmptyPdf() {

        MockMultipartFile file =
                new MockMultipartFile(
                        "file",
                        "empty.pdf",
                        "application/pdf",
                        new byte[0]
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.validatePdf(file)
        );
    }

    /* ==========================================
       TEST 3: INVALID PDF HEADER
       ========================================== */

    @Test
    void shouldRejectInvalidPdfHeader() {

        MockMultipartFile file =
                new MockMultipartFile(
                        "file",
                        "fake.pdf",
                        "application/pdf",
                        "Invalid document".getBytes(
                                StandardCharsets.US_ASCII
                        )
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.validatePdf(file)
        );
    }

    /* ==========================================
       TEST 4: BACKWARD COMPATIBILITY
       ========================================== */

    @Test
    void shouldPreserveExistingByteArrayReader()
            throws Exception {

        byte[] result =
                service.validateAndReadPdf(createPdf());

        assertArrayEquals(
                PDF_BYTES,
                result
        );
    }

    /* ==========================================
       TEST 5: STREAMING SHA-256
       ========================================== */

    @Test
    void shouldGenerateCorrectSha256()
            throws Exception {

        String expected =
                HexFormat.of().formatHex(
                        MessageDigest
                                .getInstance("SHA-256")
                                .digest(PDF_BYTES)
                );

        FileValidationService.ValidatedPdf result =
                service.validateAndFingerprint(createPdf());

        assertEquals(expected, result.sha256());

        assertEquals(
                PDF_BYTES.length,
                result.sizeBytes()
        );

        assertEquals(
                "sample.pdf",
                result.fileName()
        );

        assertEquals(
                "application/pdf",
                result.contentType()
        );
    }

    /* ==========================================
       TEST 6: DISK-BASED VALIDATION
       ========================================== */

    @Test
    void shouldValidateStoredPdf()
            throws Exception {

        Path file =
                tempDirectory.resolve("stored.pdf");

        Files.write(file, PDF_BYTES);

        assertDoesNotThrow(
                () -> service.validateStoredPdf(file)
        );

        FileValidationService.ValidatedPdf result =
                service.validateAndFingerprint(file);

        assertEquals(
                PDF_BYTES.length,
                result.sizeBytes()
        );
    }

    /* ==========================================
       TEST 7: CONSISTENT FINGERPRINT
       ========================================== */

    @Test
    void shouldGenerateSameHashForMultipartAndDisk()
            throws Exception {

        Path file =
                tempDirectory.resolve("renamed.pdf");

        Files.write(file, PDF_BYTES);

        String multipartHash =
                service.validateAndFingerprint(createPdf())
                        .sha256();

        String diskHash =
                service.validateAndFingerprint(file)
                        .sha256();

        assertEquals(
                multipartHash,
                diskHash
        );
    }

    /* ==========================================
       TEST 8: FILENAME SANITIZATION
       ========================================== */

    @Test
    void shouldSanitizeUnsafeFileNames() {

        assertEquals(
                "sample.pdf",
                service.sanitizeFileName(
                        "../../sample.pdf"
                )
        );

        assertEquals(
                "sample.pdf",
                service.sanitizeFileName(
                        "C:\\Users\\sample.pdf"
                )
        );

        assertEquals(
                "document",
                service.sanitizeFileName(null)
        );

        assertEquals(
                "document",
                service.sanitizeFileName("..")
        );
    }

    /* ==========================================
       TEST 9: CONFIGURED SIZE LIMITS
       ========================================== */

    @Test
    void shouldExposeCorrectSizeLimits() {

        assertEquals(
                MAX_PDF_BYTES,
                service.getMaxPdfSizeBytes()
        );

        assertEquals(
                25L * MIB,
                service.getMaxInMemoryPdfSizeBytes()
        );

        assertEquals(
                256 * 1024,
                service.getStreamingBufferSize()
        );
    }

    /* ==========================================
       TEST 10: REJECT PDF ABOVE 50 MiB

       Mock metadata avoids allocating 50 MiB.
       ========================================== */

    @Test
    void shouldRejectPdfAboveFiftyMiB()
            throws Exception {

        MockMultipartFile file =
                mock(MockMultipartFile.class);

        when(file.isEmpty()).thenReturn(false);

        when(file.getSize()).thenReturn(MAX_PDF_BYTES + 1);

        assertThrows(
                IllegalArgumentException.class,
                () -> service.validatePdf(file)
        );

        verify(file, never()).getInputStream();

        verify(file, never()).getBytes();
    }

    /* ==========================================
       TEST 11: PROTECT LEGACY BYTE ARRAY ENGINE
       ========================================== */

    @Test
    void shouldRejectLargePdfInLegacyReader()
            throws Exception {

        MockMultipartFile file =
                mock(MockMultipartFile.class);

        when(file.isEmpty()).thenReturn(false);

        when(file.getSize())
                .thenReturn(25L * MIB + 1);

        assertThrows(
                IllegalArgumentException.class,
                () -> service.validateAndReadPdf(file)
        );

        verify(file, never()).getInputStream();

        verify(file, never()).getBytes();
    }

    /* ==========================================
       TEST 12: IMAGE VALIDATION COMPATIBILITY
       ========================================== */

    @Test
    void shouldPreserveImageValidation() {

        MockMultipartFile image =
                new MockMultipartFile(
                        "images",
                        "sample.png",
                        "image/png",
                        new byte[]{1, 2, 3}
                );

        assertDoesNotThrow(
                () -> service.validateImages(
                        List.of(image)
                )
        );
    }

    /* ==========================================
       TEST 13: REJECT UNSUPPORTED IMAGE TYPE
       ========================================== */

    @Test
    void shouldRejectUnsupportedImageType() {

        MockMultipartFile image =
                new MockMultipartFile(
                        "images",
                        "sample.txt",
                        "text/plain",
                        new byte[]{1, 2, 3}
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.validateImages(
                        List.of(image)
                )
        );
    }

    /* ==========================================
       TEST 14: STREAMING SIZE MISMATCH
       ========================================== */

    @Test
    void shouldRejectIncompletePdfStream()
            throws Exception {

        MockMultipartFile file =
                spy(createPdf());

        when(file.getSize())
                .thenReturn((long) PDF_BYTES.length + 10);

        assertThrows(
                java.io.IOException.class,
                () -> service.validateAndFingerprint(file)
        );
    }

    /* ==========================================
       TEST 15: EXACT 50 MiB METADATA BOUNDARY
       ========================================== */

    @Test
    void shouldAcceptFiftyMiBMetadataBoundary()
            throws Exception {

        MockMultipartFile file =
                mock(MockMultipartFile.class);

        when(file.isEmpty()).thenReturn(false);

        when(file.getSize()).thenReturn(MAX_PDF_BYTES);

        when(file.getInputStream()).thenReturn(
                new java.io.ByteArrayInputStream(
                        PDF_BYTES
                )
        );

        assertDoesNotThrow(
                () -> service.validatePdf(file)
        );

        verify(file, never()).getBytes();
    }
}