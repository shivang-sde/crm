package com.shivang.crm.modules.auth.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "connect.signing")
public class CrmConnectSigningProperties {

    public static final String APPROVED_ALGORITHM = "RS256";
    public static final int MIN_RSA_KEY_BITS = 2048;
    private static final long MAX_KEY_FILE_BYTES = 64L * 1024L;
    private static final int MAX_KEY_ID_LENGTH = 128;
    private static final Pattern KEY_ID_PATTERN = Pattern.compile("^[A-Za-z0-9._:-]+$");

    private static final String PEM_BEGIN = "-----BEGIN PRIVATE KEY-----";
    private static final String PEM_END = "-----END PRIVATE KEY-----";
    private static final String PEM_MARKER = "-----BEGIN";

    private boolean enabled;
    private String keyPath;
    private String keyId;
    private String algorithm = APPROVED_ALGORITHM;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getKeyPath() { return keyPath; }
    public void setKeyPath(String keyPath) { this.keyPath = keyPath; }
    public String getKeyId() { return keyId; }
    public void setKeyId(String keyId) { this.keyId = keyId; }
    public String getAlgorithm() { return algorithm; }
    public void setAlgorithm(String algorithm) { this.algorithm = algorithm; }

    public RSAPrivateKey loadPrivateKey() {
        validate();
        byte[] keyMaterial = readKeyMaterial();
        RSAPrivateKey key = parsePkcs8RsaPrivateKey(keyMaterial);
        requireStrongKey(key);
        return key;
    }

    public void validate() {
        if (!enabled) {
            throw new IllegalStateException("connect.signing.enabled must be true before the Connect handoff token signer can be activated");
        }
        if (!APPROVED_ALGORITHM.equals(algorithm)) {
            throw new IllegalStateException("connect.signing.algorithm must be exactly 'RS256'");
        }
        if (keyPath == null || keyPath.isBlank()) {
            throw new IllegalStateException("connect.signing.key-path is required");
        }
        if (keyId == null || keyId.isBlank()) {
            throw new IllegalStateException("connect.signing.key-id is required");
        }
        String trimmedKeyId = keyId.strip();
        if (trimmedKeyId.length() > MAX_KEY_ID_LENGTH || !KEY_ID_PATTERN.matcher(trimmedKeyId).matches()) {
            throw new IllegalStateException("connect.signing.key-id must be 1-" + MAX_KEY_ID_LENGTH + " characters of [A-Za-z0-9._:-]");
        }
    }

    public String resolvedKeyId() {
        validate();
        return keyId.strip();
    }

    private byte[] readKeyMaterial() {
        Path path;
        try {
            path = Path.of(keyPath.strip());
        } catch (InvalidPathException ex) {
            throw new IllegalStateException("connect.signing.key-path is not a valid path", ex);
        }
        if (!Files.exists(path)) {
            throw new IllegalStateException("connect.signing.key-path does not exist at " + path);
        }
        if (!Files.isRegularFile(path)) {
            throw new IllegalStateException("connect.signing.key-path must be a regular file at " + path);
        }
        if (!Files.isReadable(path)) {
            throw new IllegalStateException("connect.signing.key-path is not readable at " + path);
        }
        try {
            long size = Files.size(path);
            if (size == 0L) {
                throw new IllegalStateException("connect.signing.key-path is empty at " + path);
            }
            if (size > MAX_KEY_FILE_BYTES) {
                throw new IllegalStateException("connect.signing.key-path is larger than " + MAX_KEY_FILE_BYTES + " bytes");
            }
            return Files.readAllBytes(path);
        } catch (IOException ex) {
            throw new IllegalStateException("connect.signing.key-path could not be read at " + path);
        }
    }

    private RSAPrivateKey parsePkcs8RsaPrivateKey(byte[] material) {
        byte[] der = decodeKeyMaterial(material);
        try {
            var key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
            if (!(key instanceof RSAPrivateKey rsaPrivateKey)) {
                throw new IllegalStateException("the configured signing material is not an RSA private key");
            }
            return rsaPrivateKey;
        } catch (InvalidKeySpecException ex) {
            throw new IllegalStateException("the configured signing material is not a PKCS#8 RSA private key");
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalStateException("the configured signing material is not a usable RSA private key");
        }
    }

    private byte[] decodeKeyMaterial(byte[] material) {
        String text = new String(material, StandardCharsets.US_ASCII);
        if (!text.contains(PEM_MARKER)) {
            return material;
        }
        if (!text.contains(PEM_BEGIN) || !text.contains(PEM_END)) {
            throw new IllegalStateException("the configured signing material is not an unencrypted PKCS#8 RSA private key file");
        }
        String body = text.substring(text.indexOf(PEM_BEGIN) + PEM_BEGIN.length(), text.indexOf(PEM_END));
        try {
            return Base64.getMimeDecoder().decode(body);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("the configured signing material is not valid base64 key material");
        }
    }

    private void requireStrongKey(RSAPrivateKey key) {
        int bits = key.getModulus().bitLength();
        if (bits < MIN_RSA_KEY_BITS) {
            throw new IllegalStateException("the configured RSA private key is " + bits + " bits; at least " + MIN_RSA_KEY_BITS + " bits are required");
        }
    }
}
