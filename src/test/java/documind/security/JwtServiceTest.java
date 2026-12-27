package documind.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTest {

    private static final String SECRET =
            "0123456789abcdef".repeat(4);

    private final JwtService service =
            new JwtService(SECRET, 60000);

    @Test
    void acceptsValidToken() {
        String token = service.generateToken(
                "test@example.com",
                "USER"
        );

        assertTrue(service.isTokenValid(token));
        assertEquals(
                "test@example.com",
                service.extractEmail(token)
        );
    }

    @Test
    void rejectsWrongSigningKey() {
        String token = service.generateToken(
                "test@example.com",
                "USER"
        );

        JwtService other = new JwtService(
                "abcdef0123456789".repeat(4),
                60000
        );

        assertFalse(other.isTokenValid(token));
    }

    @Test
    void rejectsTamperedSignature() {
        String token = service.generateToken(
                "test@example.com",
                "USER"
        );

        String[] parts = token.split("\\.");

        char replacement =
                parts[2].charAt(0) == 'A' ? 'B' : 'A';

        parts[2] = replacement + parts[2].substring(1);

        assertFalse(service.isTokenValid(
                String.join(".", parts)
        ));
    }

    @Test
    void rejectsExpiredToken() throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject("test@example.com")
                .expirationTime(
                        Date.from(Instant.now().minusSeconds(60))
                )
                .build();

        SignedJWT jwt = new SignedJWT(
                new JWSHeader(JWSAlgorithm.HS512),
                claims
        );

        jwt.sign(new MACSigner(
                SECRET.getBytes(StandardCharsets.UTF_8)
        ));

        assertFalse(service.isTokenValid(jwt.serialize()));
    }

    @Test
    void rejectsEncryptedTokenFormat() {
        assertFalse(service.isTokenValid("a.b.c.d.e"));
    }

    @Test
    void rejectsMalformedToken() {
        assertFalse(service.isTokenValid("invalid-token"));
        assertNull(service.extractEmail("invalid-token"));
    }

    @Test
    void rejectsWeakSecret() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new JwtService("weak-secret", 60000)
        );
    }

    @Test
    void rejectsUnexpectedAlgorithm() throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject("test@example.com")
                .expirationTime(
                        Date.from(Instant.now().plusSeconds(60))
                )
                .build();

        SignedJWT jwt = new SignedJWT(
                new JWSHeader(JWSAlgorithm.HS256),
                claims
        );

        jwt.sign(new MACSigner(
                SECRET.getBytes(StandardCharsets.UTF_8)
        ));

        assertFalse(service.isTokenValid(jwt.serialize()));
    }

    @Test
    void rejectsCompressionHeader() throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject("test@example.com")
                .expirationTime(
                        Date.from(Instant.now().plusSeconds(60))
                )
                .build();

        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.HS512)
                        .customParam("zip", "DEF")
                        .build(),
                claims
        );

        jwt.sign(new MACSigner(
                SECRET.getBytes(StandardCharsets.UTF_8)
        ));

        assertFalse(service.isTokenValid(jwt.serialize()));
    }
}