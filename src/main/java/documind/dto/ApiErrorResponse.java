package documind.dto;

public record ApiErrorResponse(
		String timestamp,
		String error,
		String message
) {
}