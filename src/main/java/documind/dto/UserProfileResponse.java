package documind.dto;

public record UserProfileResponse(
		boolean authenticated,
		String email
) {
}