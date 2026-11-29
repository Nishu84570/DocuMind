package documind.dto;

public record PdfAnalysisResponse(
		String modelUsed,
		int pageCount,
		String analysis
) {
}