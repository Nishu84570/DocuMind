package documind.dto;

public record ConvertAndAnalyzeResponse(
		String modelUsed,
		int pageCount,
		long pdfSizeBytes,
		String analysis
) {
}