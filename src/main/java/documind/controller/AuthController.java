package documind.controller;

import documind.dto.AuthResponse;
import documind.dto.LoginRequest;
import documind.dto.RegisterRequest;
import documind.dto.UserProfileResponse;
import documind.security.AuthService;
import documind.security.RememberSessionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final RememberSessionService sessions;

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(
            @Valid @RequestBody RegisterRequest request,
            @CookieValue(name = RememberSessionService.COOKIE_NAME,
                         required = false) String previousToken,
            HttpServletRequest http
    ) {
        AuthResponse response = authService.register(request);

        var session = sessions.issue(
                response.getUserId(), previousToken
        );

        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE,
                        cookie(session.token(), session.expiresAt(), http))
                .body(response);
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(
            @Valid @RequestBody LoginRequest request,
            @CookieValue(name = RememberSessionService.COOKIE_NAME,
                         required = false) String previousToken,
            HttpServletRequest http
    ) {
        AuthResponse response = authService.login(request);

        var session = sessions.issue(
                response.getUserId(), previousToken
        );

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE,
                        cookie(session.token(), session.expiresAt(), http))
                .body(response);
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(
            @CookieValue(name = RememberSessionService.COOKIE_NAME,
                         required = false) String token,
            @RequestHeader(name = "X-DocuMind-Session",
                           required = false) String sessionHeader,
            HttpServletRequest http
    ) {
        requireSessionHeader(sessionHeader);

        var renewal = sessions.refresh(token);

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE,
                        cookie(token, renewal.expiresAt(), http))
                .body(renewal.response());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @CookieValue(name = RememberSessionService.COOKIE_NAME,
                         required = false) String token,
            @RequestHeader(name = "X-DocuMind-Session",
                           required = false) String sessionHeader,
            HttpServletRequest http
    ) {
        requireSessionHeader(sessionHeader);

        sessions.revoke(token);

        return ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE,
                        cookie("", Instant.EPOCH, http))
                .build();
    }

    @GetMapping("/me")
    public ResponseEntity<UserProfileResponse> me(
            Authentication authentication
    ) {
        if (authentication == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new UserProfileResponse(false, null));
        }

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new UserProfileResponse(
                        true, authentication.getName()
                ));
    }

    private static void requireSessionHeader(String value) {
        if (!"1".equals(value)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Invalid session request."
            );
        }
    }

    private static String cookie(
            String token,
            Instant expiry,
            HttpServletRequest request
    ) {
        boolean secure = request.isSecure()
                || System.getenv("RAILWAY_ENVIRONMENT_ID") != null
                || System.getenv("RAILWAY_PUBLIC_DOMAIN") != null;

        long seconds = Math.max(
                0, Duration.between(Instant.now(), expiry).getSeconds()
        );

        return ResponseCookie
                .from(RememberSessionService.COOKIE_NAME, token)
                .httpOnly(true)
                .secure(secure)
                .sameSite("Strict")
                .path("/api/auth")
                .maxAge(Duration.ofSeconds(seconds))
                .build()
                .toString();
    }
}