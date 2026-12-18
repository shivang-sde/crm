package com.shivang.crm.modules.connect;

import java.security.interfaces.RSAPrivateKey;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.jsonwebtoken.Jwts;

/**
 * Signs the CRM-to-Connect handoff token with RS256 using JJWT.
 */
public class CrmConnectHandoffTokenSigner {

    public static final String ISSUER = "sellspark-crm-integration";
    public static final String AUDIENCE = "connect";
    public static final String AUDIENCE_CLAIM = "aud";
    public static final long TOKEN_TTL_SECONDS = 300L;
    public static final String TENANT_CLAIM = "tenant";

    private static final Logger log = LoggerFactory.getLogger(CrmConnectHandoffTokenSigner.class);

    private final RSAPrivateKey signingKey;
    private final String keyId;
    private final Clock clock;

    public CrmConnectHandoffTokenSigner(RSAPrivateKey signingKey, String keyId) {
        this(signingKey, keyId, Clock.systemUTC());
    }

    public CrmConnectHandoffTokenSigner(RSAPrivateKey signingKey, String keyId, Clock clock) {
        if (signingKey == null) {
            throw new IllegalStateException("an RSA private key is required to sign the handoff token");
        }
        if (signingKey.getModulus().bitLength() < 2048) {
            throw new IllegalStateException("the RSA private key is weaker than the required 2048 bits");
        }
        if (keyId == null || keyId.isBlank()) {
            throw new IllegalStateException("a key identifier is required for the JWT header");
        }
        if (clock == null) {
            throw new IllegalStateException("a clock is required to derive token timestamps");
        }
        this.signingKey = signingKey;
        this.keyId = keyId.strip();
        this.clock = clock;
    }

    public CrmSignedConnectHandoffToken sign(UUID userId, UUID tenantId) {
        return sign(userId, tenantId, null, null);
    }

    public CrmSignedConnectHandoffToken sign(UUID userId, UUID tenantId, String role) {
        return sign(userId, tenantId, role, null);
    }

    public CrmSignedConnectHandoffToken sign(UUID userId, UUID tenantId, String role, String email) {
        if (userId == null || tenantId == null) {
            throw new IllegalArgumentException("the authenticated principal has no user or tenant identifier");
        }

        Instant issuedAt = Instant.now(clock).truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = issuedAt.plusSeconds(TOKEN_TTL_SECONDS);

        String tokenId = UUID.randomUUID().toString();

        var builder = Jwts.builder()
                .issuer(ISSUER)
                .claim(AUDIENCE_CLAIM, AUDIENCE)
                .subject(userId.toString())
                .claim(TENANT_CLAIM, tenantId.toString());
        if (role != null && !role.isBlank()) {
            builder.claim("role", role.trim());
        }
        if (email != null && !email.isBlank()) {
            builder.claim("email", email.trim());
        }
        String token = builder
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(expiresAt))
                .id(tokenId)
                .header().keyId(keyId).type("JWT").and()
                .signWith(signingKey, Jwts.SIG.RS256)
                .compact();

        log.debug("connect handoff token signed kid={} sub={} tenant={}", keyId, userId, tenantId);

        return new CrmSignedConnectHandoffToken(token, expiresAt, tokenId);
    }
}
