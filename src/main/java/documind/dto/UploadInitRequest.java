package documind.dto;

import documind.config.PdfUploadLimits;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UploadInitRequest(

        @NotBlank(message = "File name is required.")
        @Size(
                max = 255,
                message = "File name cannot exceed 255 characters."
        )
        String fileName,

        @NotNull(message = "File size is required.")
        @Min(
                value = 5,
                message = "PDF file is too small."
        )
        @Max(
                value = PdfUploadLimits.MAX_BYTES,
                message = "PDF exceeds the maximum " + PdfUploadLimits.LABEL + " limit."
        )
        Long fileSizeBytes,

        @NotBlank(message = "SHA-256 fingerprint is required.")
        @Pattern(
                regexp = "^[a-fA-F0-9]{64}$",
                message = "Invalid SHA-256 fingerprint."
        )
        String sha256

) {
}