package documind.dto;

public record PdfPreparationResponse(

        String status,

        String fileName,

        int pageCount,

        long pdfSizeBytes,

        String processingStrategy,

        boolean cacheHit,

        long preparationTimeMs,

        String message

) {
}