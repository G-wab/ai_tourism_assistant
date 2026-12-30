package org.example.traveljavaserver;

import io.jsonwebtoken.JwtException;
import org.example.traveljavaserver.security.AuthUser;
import org.example.traveljavaserver.security.JwtService;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTest {

    private static final String SECRET = "test-jwt-74d9d57479986af1d1f3ff52336b1523d56721d2ad9bb50f";

    @Test
    void issuesAndParsesTokenWithClaims() {
        JwtService jwtService = new JwtService(SECRET, Duration.ofHours(1));
        String token = jwtService.generateToken(7L, "alice", "USER");

        AuthUser user = jwtService.parseToken(token);

        assertEquals(7L, user.id());
        assertEquals("alice", user.username());
        assertEquals("USER", user.role());
        assertEquals(3600, jwtService.getExpirationSeconds());
    }

    @Test
    void rejectsTamperedToken() {
        JwtService jwtService = new JwtService(SECRET, Duration.ofHours(1));
        String token = jwtService.generateToken(1L, "alice", "USER");
        String tampered = token.substring(0, token.length() - 1) + (token.endsWith("a") ? "b" : "a");

        assertThrows(JwtException.class, () -> jwtService.parseToken(tampered));
    }

    @Test
    void rejectsSecretShorterThan32Bytes() {
        assertThrows(IllegalStateException.class, () -> new JwtService("too-short", Duration.ofHours(1)));
    }
}
