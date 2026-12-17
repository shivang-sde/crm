package com.shivang.crm.modules.connect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;

class CrmConnectHandoffTokenSignerTest {

    private static final String KEY_ID = "crm-signing-2026-12";
    private static final UUID USER_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID TENANT_ID = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
    private static final Instant NOW = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);

    private static KeyPair keyPair;
    private static KeyPair otherKeyPair;

    @BeforeAll
    static void generateEphemeralKeyPairs() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keyPair = generator.generateKeyPair();
        otherKeyPair = generator.generateKeyPair();
    }

    private static CrmConnectHandoffTokenSigner signer() {
        return new CrmConnectHandoffTokenSigner((RSAPrivateKey) keyPair.getPrivate(), KEY_ID,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static CrmSignedConnectHandoffToken sign() {
        return signer().sign(USER_ID, TENANT_ID);
    }

    @Test
    void signsRs256TokenVerifiableWithCorrespondingPublicKey() {
        String token = sign().token();
        Claims claims = Jwts.parser().verifyWith((RSAPublicKey) keyPair.getPublic()).build().parseSignedClaims(token).getPayload();
        assertThat(claims.getSubject()).isEqualTo(USER_ID.toString());
    }

    @Test
    void headerCarriesConfiguredKid() throws Exception {
        String token = sign().token();
        String[] parts = token.split("\\.");
        String headerJson = new String(Base64.getUrlDecoder().decode(parts[0]));
        assertThat(headerJson).contains("\"kid\":\"" + KEY_ID + "\"");
        assertThat(headerJson).contains("\"alg\":\"RS256\"");
    }

    @Test
    void carriesApprovedIssuerAndStringAudience() {
        Claims claims = Jwts.parser().verifyWith((RSAPublicKey) keyPair.getPublic()).build().parseSignedClaims(sign().token()).getPayload();
        assertThat(claims.getIssuer()).isEqualTo("sellspark-crm-integration");
        assertThat(claims.getAudience()).contains("connect");
    }

    @Test
    void subjectAndTenantAreStrings() {
        Claims claims = Jwts.parser().verifyWith((RSAPublicKey) keyPair.getPublic()).build().parseSignedClaims(sign().token()).getPayload();
        assertThat(claims.getSubject()).isEqualTo(USER_ID.toString());
        assertThat(claims.get("tenant", String.class)).isEqualTo(TENANT_ID.toString());
    }

    @Test
    void issuedAtAndExpiryAreIntegerEpochSeconds() {
        Claims claims = Jwts.parser().verifyWith((RSAPublicKey) keyPair.getPublic()).build().parseSignedClaims(sign().token()).getPayload();
        assertThat(claims.getIssuedAt().toInstant().getEpochSecond()).isEqualTo(NOW.getEpochSecond());
        assertThat(claims.getExpiration().toInstant().getEpochSecond()).isEqualTo(NOW.plusSeconds(300).getEpochSecond());
    }

    @Test
    void expiryIsExactlyThreeHundredSecondsAfterIssue() {
        Claims claims = Jwts.parser().verifyWith((RSAPublicKey) keyPair.getPublic()).build().parseSignedClaims(sign().token()).getPayload();
        long iat = claims.getIssuedAt().toInstant().getEpochSecond();
        long exp = claims.getExpiration().toInstant().getEpochSecond();
        assertThat(exp - iat).isEqualTo(300L);
    }

    @Test
    void everyIssuanceUsesAFreshUuidV4Jti() {
        String first = sign().tokenId();
        String second = sign().tokenId();
        assertThat(first).isNotEqualTo(second);
        assertThat(UUID.fromString(first).version()).isEqualTo(4);
        assertThat(UUID.fromString(second).version()).isEqualTo(4);
    }

    @Test
    void tokenIsNotVerifiableWithAnotherKeyPair() {
        String token = sign().token();
        assertThatThrownBy(() -> Jwts.parser().verifyWith((RSAPublicKey) otherKeyPair.getPublic()).build().parseSignedClaims(token))
                .isInstanceOf(Exception.class);
    }

    @Test
    void rejectsNullUserIdOrTenantId() {
        assertThatThrownBy(() -> signer().sign(null, TENANT_ID)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> signer().sign(USER_ID, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsConstructionWithoutAKeyOrKeyIdentifier() {
        assertThatThrownBy(() -> new CrmConnectHandoffTokenSigner(null, KEY_ID)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new CrmConnectHandoffTokenSigner((RSAPrivateKey) keyPair.getPrivate(), " ")).isInstanceOf(IllegalStateException.class);
    }
}
