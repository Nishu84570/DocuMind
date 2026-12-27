package documind.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

@Service
public class JwtService {

    private static final int MAX_TOKEN_LENGTH = 8192;

    private final byte[] signingKey;
    private final JWSAlgorithm algorithm;
    private final long expirationMs;

    public JwtService(
            @Value("${jwt.secret}") String secret,
            @Value("${jwt.expiration-ms}") long expirationMs
    ) {
        this.signingKey = secret.getBytes(StandardCharsets.UTF_8);

        if (signingKey.length < 32) {
            throw new IllegalArgumentException(
                    "JWT secret must contain at least 32 bytes."
            );
        }

        if (expirationMs <= 0) {
            throw new IllegalArgumentException(
                    "JWT expiration must be positive."
            );
        }

        this.algorithm = signingKey.length >= 64
                ? JWSAlgorithm.HS512
                : signingKey.length >= 48
                ? JWSAlgorithm.HS384
                : JWSAlgorithm.HS256;

        this.expirationMs = expirationMs;
    }

    public String generateToken(String email, String role) {
        Instant now = Instant.now();

        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(email)
                .claim("role", role)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusMillis(expirationMs)))
                .build();

        SignedJWT jwt = new SignedJWT(
                new JWSHeader(algorithm),
                claims
        );

        try {
            jwt.sign(new MACSigner(signingKey));
            return jwt.serialize();
        } catch (JOSEException ex) {
            throw new IllegalStateException(
                    "Unable to generate authentication token.",
                    ex
            );
        }
    }

    public String extractEmail(String token) {
        try {
            return parseClaims(token).getSubject();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    public boolean isTokenValid(String token) {
        try {
            parseClaims(token);
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private JWTClaimsSet parseClaims(String token) {

        if (token == null
                || token.length() > MAX_TOKEN_LENGTH
                || !token.matches(
                    "[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+"
                )) {

            throw new IllegalArgumentException(
                    "Invalid signed JWT format."
            );
        }

        try {
            SignedJWT jwt = SignedJWT.parse(token);
            JWSHeader header = jwt.getHeader();

            if (!algorithm.equals(header.getAlgorithm())
                    || header.getCustomParams().containsKey("zip")
                    || (header.getCriticalParams() != null
                        && !header.getCriticalParams().isEmpty())) {

                throw new IllegalArgumentException(
                        "Unsupported JWT header."
                );
            }

            if (!jwt.verify(new MACVerifier(signingKey))) {
                throw new IllegalArgumentException(
                        "Invalid JWT signature."
                );
            }

            JWTClaimsSet claims = jwt.getJWTClaimsSet();

            Date now = new Date();
            Date expiry = claims.getExpirationTime();
            Date notBefore = claims.getNotBeforeTime();

            if (expiry == null
                    || !expiry.after(now)
                    || claims.getSubject() == null
                    || claims.getSubject().isBlank()
                    || (notBefore != null && notBefore.after(now))) {

                throw new IllegalArgumentException(
                        "Invalid or expired JWT claims."
                );
            }

            return claims;

        } catch (Exception ex) {
            throw new IllegalArgumentException(
                    "Invalid authentication token.",
                    ex
            );
        }
    }
}