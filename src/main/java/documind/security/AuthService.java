package documind.security;

import documind.dto.AuthResponse;
import documind.dto.LoginRequest;
import documind.dto.RegisterRequest;
import documind.entity.AppUser;
import documind.repository.AppUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AuthService {

	private final AppUserRepository userRepository;
	private final PasswordEncoder passwordEncoder;
	private final JwtService jwtService;

	@Transactional
	public AuthResponse register(RegisterRequest request) {
		String normalizedEmail = request.email().trim().toLowerCase();
		if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
			throw new IllegalArgumentException("An account with this email already exists.");
		}

		AppUser user = AppUser.builder()
				.fullName(request.fullName().trim())
				.email(normalizedEmail)
				.passwordHash(passwordEncoder.encode(request.password()))
				.role("USER")
				.build();

		AppUser saved = userRepository.save(user);
		String token = jwtService.generateToken(saved.getEmail(), saved.getRole());

		return buildAuthResponse(
				token,
				"Bearer",
				saved.getId(),
				saved.getFullName(),
				saved.getEmail(),
				saved.getRole()
		);
	}

	@Transactional(readOnly = true)
	public AuthResponse login(LoginRequest request) {
		String normalizedEmail = request.email().trim().toLowerCase();
		AppUser user = userRepository.findByEmailIgnoreCase(normalizedEmail)
				.orElseThrow(() -> new IllegalArgumentException("Invalid email or password."));

		if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
			throw new IllegalArgumentException("Invalid email or password.");
		}

		String token = jwtService.generateToken(user.getEmail(), user.getRole());
		return buildAuthResponse(
				token,
				"Bearer",
				user.getId(),
				user.getFullName(),
				user.getEmail(),
				user.getRole()
		);
	}

	private AuthResponse buildAuthResponse(
			String token,
			String tokenType,
			Long userId,
			String fullName,
			String email,
			String role) {
		AuthResponse response = new AuthResponse();
		response.setToken(token);
		response.setTokenType(tokenType);
		response.setUserId(userId);
		response.setFullName(fullName);
		response.setEmail(email);
		response.setRole(role);
		return response;
	}

}