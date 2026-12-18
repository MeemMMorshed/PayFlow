package com.payflow.account.auth;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import com.payflow.account.api.ApiException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    private final TokenService tokens;

    public AuthService(JdbcTemplate jdbc, PasswordEncoder passwords, TokenService tokens) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.tokens = tokens;
    }

    @Transactional
    public UUID register(String email, String password) {
        UUID userId = UUID.randomUUID();
        String normalized = email.strip().toLowerCase(Locale.ROOT);
        try {
            jdbc.update("insert into account.users(id, normalized_email, password_hash, status) values (?, ?, ?, 'ACTIVE')",
                    userId, normalized, passwords.encode(password));
            jdbc.update("insert into account.user_roles(user_id, role) values (?, 'CUSTOMER')", userId);
        } catch (DuplicateKeyException duplicate) {
            throw new ApiException(HttpStatus.CONFLICT, "Email already registered");
        }
        return userId;
    }

    @Transactional
    public Tokens login(String email, String password) {
        String normalized = email.strip().toLowerCase(Locale.ROOT);
        var users = jdbc.query("select id, password_hash, status from account.users where normalized_email = ?",
                (rs, n) -> new UserRow(rs.getObject("id", UUID.class), rs.getString("password_hash"),
                        rs.getString("status")), normalized);
        if (users.isEmpty() || !users.getFirst().status().equals("ACTIVE")
                || !passwords.matches(password, users.getFirst().passwordHash())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }
        return issue(users.getFirst().id());
    }

    @Transactional
    public Tokens refresh(String refreshToken) {
        var sessions = jdbc.query("""
                select s.id, s.user_id, s.expires_at, s.revoked_at, u.status
                from account.refresh_sessions s join account.users u on u.id = s.user_id
                where s.token_hash = ? for update of s
                """, (rs, n) -> session(rs), tokens.hash(refreshToken));
        if (sessions.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Invalid refresh token");
        }
        var session = sessions.getFirst();
        if (session.revokedAt() != null || !session.expiresAt().isAfter(Instant.now())
                || !session.userStatus().equals("ACTIVE")) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Invalid refresh token");
        }
        jdbc.update("update account.refresh_sessions set revoked_at = now() where id = ?", session.id());
        return issue(session.userId());
    }

    @Transactional
    public void logout(UUID userId, String refreshToken) {
        jdbc.update("update account.refresh_sessions set revoked_at = now() where token_hash = ? and user_id = ? and revoked_at is null",
                tokens.hash(refreshToken), userId);
    }

    private Tokens issue(UUID userId) {
        String refresh = tokens.newRefreshToken();
        jdbc.update("insert into account.refresh_sessions(id, user_id, token_hash, expires_at) values (?, ?, ?, ?)",
                UUID.randomUUID(), userId, tokens.hash(refresh), java.sql.Timestamp.from(tokens.refreshExpiry()));
        return new Tokens(tokens.accessToken(userId), refresh, "Bearer", tokens.accessLifetimeSeconds());
    }

    private static SessionRow session(ResultSet rs) throws SQLException {
        var revoked = rs.getTimestamp("revoked_at");
        return new SessionRow(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getTimestamp("expires_at").toInstant(), revoked == null ? null : revoked.toInstant(),
                rs.getString("status"));
    }

    private record UserRow(UUID id, String passwordHash, String status) {}
    private record SessionRow(UUID id, UUID userId, Instant expiresAt, Instant revokedAt, String userStatus) {}
    public record Tokens(String accessToken, String refreshToken, String tokenType, int expiresInSeconds) {}
}
