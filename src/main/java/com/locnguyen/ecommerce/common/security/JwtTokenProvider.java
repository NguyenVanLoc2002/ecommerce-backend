package com.locnguyen.ecommerce.common.security;

import com.locnguyen.ecommerce.common.config.AppProperties;
import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * Stateless JWT token generation and validation.
 *
 * <p>Token design:
 * <ul>
 *   <li><b>Access token</b> — contains {@code sub} (username) + {@code roles} claim.
 *       Short-lived (default 1 hour). Used by API clients on every request.</li>
 *   <li><b>Refresh token</b> — contains {@code sub}, token type, session id ({@code jti}),
 *       principal identity, and a family id for rotation/reuse detection.
 *       Long-lived (default 7 days). Used solely to obtain a new access token.</li>
 * </ul>
 *
 * <p>The filter chain ({@link JwtAuthenticationFilter}) validates access tokens and builds
 * the {@code Authentication} from claims — no database lookup is performed per request.
 *
 * <p><b>Production secret requirement:</b> The JWT secret must be at least 256 bits (32 bytes).
 * Generate with: {@code openssl rand -base64 64}
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtTokenProvider {

    private static final String ROLES_CLAIM = "roles";
    private static final String TOKEN_TYPE_CLAIM = "type";
    private static final String PRINCIPAL_TYPE_CLAIM = "ptype";
    private static final String PRINCIPAL_ID_CLAIM = "pid";
    private static final String FAMILY_ID_CLAIM = "fid";
    private static final String ACCESS_TOKEN_TYPE = "access";
    private static final String REFRESH_TOKEN_TYPE = "refresh";

    private final AppProperties appProperties;

    // ─── Token generation ────────────────────────────────────────────────────

    /**
     * Generate a signed access token carrying the user's roles.
     *
     * @param username authenticated user's identifier (typically email)
     * @param roles    list of role names WITHOUT "ROLE_" prefix (e.g., ["ADMIN", "STAFF"])
     */
    public String generateAccessToken(String username, List<String> roles) {
        return generateAccessToken(username, roles, null);
    }

    public String generateAccessToken(String username, List<String> roles, String familyId) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + appProperties.getJwt().getAccessTokenExpiration());

        return Jwts.builder()
                .subject(username)
                .id(UUID.randomUUID().toString())
                .claim(ROLES_CLAIM, roles)
                .claim(FAMILY_ID_CLAIM, familyId)
                .claim(TOKEN_TYPE_CLAIM, ACCESS_TOKEN_TYPE)
                .issuedAt(now)
                .expiration(expiry)
                .signWith(signingKey())
                .compact();
    }

    /**
     * Generate a signed refresh token carrying the claims needed for
     * server-side session validation and rotation.
     *
     * @param username authenticated user's identifier
     */
    public String generateRefreshToken(String username,
                                       AuthPrincipalType principalType,
                                       UUID principalId,
                                       String sessionId,
                                       String familyId) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + appProperties.getJwt().getRefreshTokenExpiration());

        return Jwts.builder()
                .subject(username)
                .id(sessionId)
                .claim(TOKEN_TYPE_CLAIM, REFRESH_TOKEN_TYPE)
                .claim(PRINCIPAL_TYPE_CLAIM, principalType.name())
                .claim(PRINCIPAL_ID_CLAIM, principalId.toString())
                .claim(FAMILY_ID_CLAIM, familyId)
                .issuedAt(now)
                .expiration(expiry)
                .signWith(signingKey())
                .compact();
    }

    // ─── Validation ──────────────────────────────────────────────────────────

    /**
     * Validate token signature and expiration.
     *
     * @param token raw JWT string
     * @return {@code true} if token is valid and not expired
     */
    public boolean validateToken(String token) {
        if (token == null || token.isBlank()) return false;
        try {
            parseClaims(token);
            return true;
        } catch (ExpiredJwtException e) {
            log.warn("JWT token expired: {}", e.getMessage());
        } catch (UnsupportedJwtException e) {
            log.warn("Unsupported JWT token: {}", e.getMessage());
        } catch (MalformedJwtException e) {
            log.warn("Malformed JWT token: {}", e.getMessage());
        } catch (io.jsonwebtoken.security.SecurityException e) {
            log.warn("Invalid JWT signature: {}", e.getMessage());
        } catch (IllegalArgumentException e) {
            log.warn("JWT claims string is empty or null: {}", e.getMessage());
        }
        return false;
    }

    /**
     * Returns {@code true} if the token is structurally valid but expired.
     * Used by the auth service to allow refresh-token-based access token renewal.
     */
    public boolean isTokenExpired(String token) {
        try {
            parseClaims(token);
            return false;
        } catch (ExpiredJwtException e) {
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Returns {@code true} if this token was issued as an access token.
     */
    public boolean isAccessToken(String token) {
        try {
            return ACCESS_TOKEN_TYPE.equals(parseClaims(token).get(TOKEN_TYPE_CLAIM));
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Returns {@code true} if this token was issued as a refresh token.
     */
    public boolean isRefreshToken(String token) {
        try {
            return REFRESH_TOKEN_TYPE.equals(parseClaims(token).get(TOKEN_TYPE_CLAIM));
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    // ─── Claims extraction ───────────────────────────────────────────────────

    /**
     * Extract the username (subject) from a valid token.
     *
     * @param token a token for which {@link #validateToken(String)} returned {@code true}
     */
    public String extractUsername(String token) {
        return parseClaims(token).getSubject();
    }

    /**
     * Extract the roles list from a valid access token.
     * Returns an empty list for refresh tokens (which carry no roles).
     *
     * @param token a token for which {@link #validateToken(String)} returned {@code true}
     */
    @SuppressWarnings("unchecked")
    public List<String> extractRoles(String token) {
        Object roles = parseClaims(token).get(ROLES_CLAIM);
        if (roles instanceof List<?> list) {
            return list.stream()
                    .map(Object::toString)
                    .toList();
        }
        return Collections.emptyList();
    }

    /**
     * Get the expiration date of a valid token.
     */
    public Date extractExpiration(String token) {
        return parseClaims(token).getExpiration();
    }

    /**
     * Extract claims from an expired token without throwing.
     * Used by the auth service to identify the subject of an expired access token
     * during the refresh flow.
     *
     * @return claims if token is expired, {@code null} if token is invalid for other reasons
     */
    public Claims extractExpiredClaims(String token) {
        try {
            parseClaims(token);
            return null; // token is not expired
        } catch (ExpiredJwtException e) {
            return e.getClaims();
        }
    }

    public String extractAccessTokenFamilyId(String token) {
        return parseClaims(token).get(FAMILY_ID_CLAIM, String.class);
    }

    public RefreshTokenClaims extractRefreshTokenClaims(String token) {
        return buildRefreshTokenClaims(parseClaims(token));
    }

    public RefreshTokenClaims extractRefreshTokenClaimsAllowExpired(String token) {
        try {
            return buildRefreshTokenClaims(parseClaims(token));
        } catch (ExpiredJwtException e) {
            return buildRefreshTokenClaims(e.getClaims());
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }

    // ─── Internal ────────────────────────────────────────────────────────────

    private Claims parseClaims(String token) {
        return Jwts.parser()
                .verifyWith(signingKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    private SecretKey signingKey() {
        return Keys.hmacShaKeyFor(
                appProperties.getJwt().getSecret().getBytes(StandardCharsets.UTF_8)
        );
    }

    private RefreshTokenClaims buildRefreshTokenClaims(Claims claims) {
        if (claims == null) {
            return null;
        }

        try {
            String tokenType = claims.get(TOKEN_TYPE_CLAIM, String.class);
            String sessionId = claims.getId();
            String principalType = claims.get(PRINCIPAL_TYPE_CLAIM, String.class);
            String principalId = claims.get(PRINCIPAL_ID_CLAIM, String.class);
            String familyId = claims.get(FAMILY_ID_CLAIM, String.class);

            if (!REFRESH_TOKEN_TYPE.equals(tokenType)
                    || sessionId == null
                    || principalType == null
                    || principalId == null
                    || familyId == null) {
                return null;
            }

            return new RefreshTokenClaims(
                    claims.getSubject(),
                    AuthPrincipalType.valueOf(principalType),
                    UUID.fromString(principalId),
                    sessionId,
                    familyId,
                    claims.getIssuedAt(),
                    claims.getExpiration()
            );
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public record RefreshTokenClaims(
            String username,
            AuthPrincipalType principalType,
            UUID principalId,
            String sessionId,
            String familyId,
            Date issuedAt,
            Date expiresAt
    ) {
    }
}
