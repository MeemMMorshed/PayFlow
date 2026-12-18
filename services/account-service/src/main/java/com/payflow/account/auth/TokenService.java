package com.payflow.account.auth;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.stereotype.Service;

@Service
public class TokenService {
    private final JwtEncoder encoder;
    private final Clock clock = Clock.systemUTC();
    private final SecureRandom random = new SecureRandom();
    private final String issuer;
    private final String audience;
    private final long accessMinutes;
    private final long refreshDays;

    public TokenService(JwtEncoder encoder, @Value("${payflow.jwt.issuer}") String issuer,
                        @Value("${payflow.jwt.audience}") String audience,
                        @Value("${payflow.jwt.access-minutes}") long accessMinutes,
                        @Value("${payflow.jwt.refresh-days}") long refreshDays) {
        this.encoder = encoder;
        this.issuer = issuer;
        this.audience = audience;
        this.accessMinutes = accessMinutes;
        this.refreshDays = refreshDays;
    }

    public String accessToken(UUID userId) {
        Instant now = clock.instant();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer).audience(java.util.List.of(audience)).subject(userId.toString())
                .issuedAt(now).expiresAt(now.plusSeconds(accessMinutes * 60)).id(UUID.randomUUID().toString())
                .claim("roles", java.util.List.of("CUSTOMER")).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims))
                .getTokenValue();
    }

    public String newRefreshToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public Instant refreshExpiry() {
        return clock.instant().plusSeconds(refreshDays * 86_400);
    }

    public int accessLifetimeSeconds() {
        return Math.toIntExact(accessMinutes * 60);
    }
}
