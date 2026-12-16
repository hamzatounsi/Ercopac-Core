package com.ercopac.ercopac_tracker.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Collection;
import java.util.List;

@Service
public class JwtService {
    /** Claim holding users.auth_version at issue time. */
    public static final String AUTH_VERSION_CLAIM = "authVersion";

    private final String secret;

    public JwtService(@Value("${jwt.secret}") String secret) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("jwt.secret must be at least 32 bytes for HS256");
        }
        this.secret = secret;
    }

    // ✅ FIX: overload kept for backward compatibility with any existing
    // caller that doesn't yet pass fullName — falls back to username so
    // the frontend still shows something reasonable instead of breaking.
    public String generateToken(
            Long userId,
            String username,
            Collection<String> roles,
            Long organisationId,
            String organisationName
    ) {
        return generateToken(userId, username, username, roles, organisationId, organisationName, 6 * 60 * 60 * 1000L);
    }

    public String generateToken(
            Long userId,
            String username,
            String fullName,
            Collection<String> roles,
            Long organisationId,
            String organisationName
    ) {
        return generateToken(userId, username, fullName, roles, organisationId, organisationName, 6 * 60 * 60 * 1000L);
    }

    public String generateToken(
            Long userId,
            String username,
            Collection<String> roles,
            Long organisationId,
            String organisationName,
            long expirationMillis
    ) {
        return generateToken(userId, username, username, roles, organisationId, organisationName, expirationMillis);
    }

    // ✅ FIX: fullName claim added — this is what the frontend's
    // getCurrentUsername() reads first (payload.fullName) to display the
    // real logged-in user's name instead of falling back to their email.
    public String generateToken(
            Long userId,
            String username,
            String fullName,
            Collection<String> roles,
            Long organisationId,
            String organisationName,
            long expirationMillis
    ) {
        return generateToken(userId, username, fullName, roles, organisationId, organisationName, null, expirationMillis);
    }

    /** userType (INTERNAL / CUSTOMER) lets the frontend hide everything but Ticketing for customer users. */
    public String generateToken(
            Long userId,
            String username,
            String fullName,
            Collection<String> roles,
            Long organisationId,
            String organisationName,
            String userType,
            long expirationMillis
    ) {
        return generateToken(userId, username, fullName, roles, organisationId, organisationName, userType,
                null, expirationMillis);
    }

    /**
     * Sign-in tokens: authVersion is the user's users.auth_version when the credentials were checked.
     * A password change increments that column, and {@link #authVersionMatches} then refuses the token.
     */
    public String generateToken(
            Long userId,
            String username,
            String fullName,
            Collection<String> roles,
            Long organisationId,
            String organisationName,
            String userType,
            Long authVersion,
            long expirationMillis
    ) {
        long safeExpirationMillis = Math.max(60_000L, expirationMillis);
        var builder = Jwts.builder();
        if (authVersion != null) {
            builder.claim(AUTH_VERSION_CLAIM, authVersion);
        }
        return builder
                .setSubject(username)
                .claim("userId", userId)
                .claim("fullName", fullName)
                .claim("roles", roles == null ? List.of() : roles.stream().distinct().toList())
                .claim("organisationId", organisationId)
                .claim("organisationName", organisationName)
                .claim("userType", userType == null ? "INTERNAL" : userType)
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + safeExpirationMillis))
                .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)), SignatureAlgorithm.HS256)
                .compact();
    }

    public Claims parseClaims(String token) {
        return Jwts.parserBuilder()
                .setSigningKey(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)))
                .build()
                .parseClaimsJws(token)
                .getBody();
    }

    public String extractUsername(String token) {
        return parseClaims(token).getSubject();
    }

    public Long extractUserId(String token) {
        Object value = parseClaims(token).get("userId");
        return value == null ? null : Long.valueOf(value.toString());
    }

    public String extractFullName(String token) {
        Object value = parseClaims(token).get("fullName");
        return value == null ? null : value.toString();
    }

    public List<String> extractRoles(String token) {
        Claims claims = parseClaims(token);
        Object value = claims.get("roles");
        if (value instanceof Collection<?> collection) {
            return collection.stream().map(Object::toString).toList();
        }
        // Accept already-issued single-role tokens during the deployment transition.
        Object legacyRole = claims.get("role");
        return legacyRole == null ? List.of() : List.of(legacyRole.toString());
    }

    public Long extractOrganisationId(String token) {
        Object value = parseClaims(token).get("organisationId");
        return value == null ? null : Long.valueOf(value.toString());
    }

    /** null for tokens issued before the claim existed. */
    public Long extractAuthVersion(String token) {
        Object value = parseClaims(token).get(AUTH_VERSION_CLAIM);
        return value == null ? null : Long.valueOf(value.toString());
    }

    /**
     * Whether a token issued with tokenVersion may still authenticate a user whose current
     * users.auth_version is currentVersion. Tokens without the claim (issued before this check was
     * deployed) are accepted only while the user's sessions were never revoked (version 0) and only
     * while acceptLegacyTokens is on; once all of them have expired (at most 12 hours after the
     * deployment) the setting is turned off.
     */
    public static boolean authVersionMatches(Long tokenVersion, long currentVersion, boolean acceptLegacyTokens) {
        if (tokenVersion == null) {
            return acceptLegacyTokens && currentVersion == 0L;
        }
        return tokenVersion == currentVersion;
    }

    public String extractOrganisationName(String token) {
        Object value = parseClaims(token).get("organisationName");
        return value == null ? null : value.toString();
    }
}
