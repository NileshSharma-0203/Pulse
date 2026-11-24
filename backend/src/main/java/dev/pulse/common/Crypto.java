package dev.pulse.common;

import dev.pulse.config.PulseProperties;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * AES-256-GCM envelope for secrets at rest (monitor headers, webhook URLs), plus hashing and
 * secure token helpers. Ciphertext layout: [version:1][iv:12][ciphertext+tag].
 */
@Component
public class Crypto {
    private static final Logger log = LoggerFactory.getLogger(Crypto.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final byte VERSION = 1;
    private final SecretKeySpec key;
    /** Older keys accepted for decryption only, so ENCRYPTION_KEY can be rotated without downtime. */
    private final java.util.List<SecretKeySpec> previousKeys = new java.util.ArrayList<>();

    public Crypto(PulseProperties props) {
        String configured = props.security().encryptionKey();
        byte[] raw;
        if (configured == null || configured.isBlank()) {
            log.warn("ENCRYPTION_KEY is not set: using an ephemeral key. Encrypted data will be unreadable after restart. "
                    + "Never run like this in production.");
            raw = new byte[32];
            RANDOM.nextBytes(raw);
        } else {
            raw = Base64.getDecoder().decode(configured.trim());
            if (raw.length != 32) throw new IllegalStateException("ENCRYPTION_KEY must be 32 bytes, base64-encoded");
        }
        this.key = new SecretKeySpec(raw, "AES");
        String prev = props.security().encryptionKeyPrevious();
        if (prev != null && !prev.isBlank()) {
            for (String k : prev.split(",")) {
                byte[] b = Base64.getDecoder().decode(k.trim());
                if (b.length != 32) throw new IllegalStateException("ENCRYPTION_KEY_PREVIOUS entries must be 32 bytes");
                previousKeys.add(new SecretKeySpec(b, "AES"));
            }
        }
    }

    /** True if the blob was encrypted with the current key (false means: re-encrypt during rotation). */
    public boolean isCurrentKey(byte[] blob) {
        try {
            decryptWith(key, blob);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public byte[] encrypt(String plaintext) {
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(1 + iv.length + ct.length).put(VERSION).put(iv).put(ct).array();
        } catch (Exception e) {
            throw new IllegalStateException("Encryption failed", e);
        }
    }

    public String decrypt(byte[] blob) {
        try {
            return decryptWith(key, blob);
        } catch (Exception first) {
            for (SecretKeySpec k : previousKeys) {
                try {
                    return decryptWith(k, blob);
                } catch (Exception ignored) {
                    // try the next key
                }
            }
            throw new IllegalStateException("Decryption failed", first);
        }
    }

    private static String decryptWith(SecretKeySpec key, byte[] blob) throws Exception {
        {
            ByteBuffer buf = ByteBuffer.wrap(blob);
            if (buf.get() != VERSION) throw new IllegalStateException("Unknown ciphertext version");
            byte[] iv = new byte[12];
            buf.get(iv);
            byte[] ct = new byte[buf.remaining()];
            buf.get(ct);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            return new String(c.doFinal(ct), StandardCharsets.UTF_8);
        }
    }

    public static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String hmacSha256Hex(String secret, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** URL-safe random token with {@code bytes} bytes of entropy. */
    public static String randomToken(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    /** Base64 of 32 random bytes: the ENCRYPTION_KEY format. */
    public static String randomBase64Key() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getEncoder().encodeToString(b);
    }

    public static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
