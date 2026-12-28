package documind.security;

import documind.dto.AuthResponse;
import documind.repository.AppUserRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

@Service
public class RememberSessionService {

    public static final String COOKIE_NAME = "documind_remember";

    private final SecureRandom random = new SecureRandom();
    private final JdbcTemplate jdbc;
    private final AppUserRepository users;
    private final JwtService jwt;

    public RememberSessionService(
            JdbcTemplate jdbc,
            AppUserRepository users,
            JwtService jwt
    ) {
        this.jdbc = jdbc;
        this.users = users;
        this.jwt = jwt;
    }

    public record Session(String token, Instant expiresAt) {}

    public record Renewal(
            AuthResponse response,
            Instant expiresAt
    ) {}

    private record SessionRow(Long userId, Instant expiresAt) {}

    @Transactional
    public Session issue(Long userId, String previousToken) {

        revokeInternal(previousToken);

        jdbc.update("""
                DELETE FROM auth_remember_sessions
                WHERE expires_at <= NOW()
                """);

        byte[] bytes = new byte[32];
        random.nextBytes(bytes);

        String token = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(bytes);

        Instant expiry = jdbc.queryForObject("""
                INSERT INTO auth_remember_sessions (
                    token_hash, user_id, expires_at
                )
                VALUES (?, ?, NOW() + INTERVAL '30 days')
                RETURNING expires_at
                """,
                (rs, row) -> rs.getTimestamp(1).toInstant(),
                hash(token),
                userId
        );

        return new Session(token, expiry);
    }

    @Transactional
    public Renewal refresh(String token) {

        if (!validFormat(token)) {
            throw expired();
        }

        var rows = jdbc.query("""
                UPDATE auth_remember_sessions
                SET expires_at = LEAST(
                    NOW() + INTERVAL '30 days',
                    created_at + INTERVAL '90 days'
                )
                WHERE token_hash = ?
                  AND expires_at > NOW()
                  AND created_at + INTERVAL '90 days' > NOW()
                RETURNING user_id, expires_at
                """,
                (rs, row) -> new SessionRow(
                    rs.getLong("user_id"),
                    rs.getTimestamp("expires_at").toInstant()
                ),
                hash(token)
        );

        if (rows.isEmpty()) {
            throw expired();
        }

        SessionRow session = rows.get(0);

        var user = users.findById(session.userId())
                .orElseThrow(RememberSessionService::expired);

        AuthResponse response = new AuthResponse();

        response.setToken(
                jwt.generateToken(user.getEmail(), user.getRole())
        );
        response.setTokenType("Bearer");
        response.setUserId(user.getId());
        response.setFullName(user.getFullName());
        response.setEmail(user.getEmail());
        response.setRole(user.getRole());

        return new Renewal(response, session.expiresAt());
    }

    @Transactional
    public void revoke(String token) {
        revokeInternal(token);
    }

    private void revokeInternal(String token) {
        if (validFormat(token)) {
            jdbc.update("""
                    DELETE FROM auth_remember_sessions
                    WHERE token_hash = ?
                    """, hash(token));
        }
    }

    private static boolean validFormat(String token) {
        return token != null
                && token.matches("[A-Za-z0-9_-]{43}");
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256")
                            .digest(token.getBytes(StandardCharsets.UTF_8))
            );
        } catch (Exception ex) {
            throw new IllegalStateException(
                    "Unable to hash session identifier.", ex
            );
        }
    }

    private static ResponseStatusException expired() {
        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Your session has expired. Please sign in again."
        );
    }
}