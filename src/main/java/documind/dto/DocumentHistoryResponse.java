package documind.dto;

import java.time.Instant;

public record DocumentHistoryResponse(
		Long id,
		String operationType,
		String sourceName,
		int pageCount,
		long pdfSizeBytes,
		String modelUsed,
		String promptUsed,
		String analysisResult,
		Instant createdAt
) {
}