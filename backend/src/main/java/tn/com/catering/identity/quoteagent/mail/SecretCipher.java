package tn.com.catering.identity.quoteagent.mail;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Encrypts the mailbox passwords kept in the database (AES-256-GCM). The key
 * comes from the server's environment, MAIL_SECRET_KEY, or the JWT secret when
 * that is not set, so a copy of the database alone does not reveal them.
 * Changing that secret makes the stored passwords unreadable: they are then
 * typed again in the back office.
 */
@Component
public class SecretCipher {

    private static final String PREFIX = "v1:";
    private static final int IV_BYTES = 12;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;

    public SecretCipher(@Value("${app.mail.secret-key:}") String mailSecret, @Value("${app.jwt.secret:}") String jwtSecret) {
        String secret = mailSecret != null && !mailSecret.isBlank() ? mailSecret : jwtSecret;
        this.key = secret == null || secret.isBlank() ? null : new SecretKeySpec(sha256(secret.trim()), "AES");
    }

    public boolean available() {
        return key != null;
    }

    public String encrypt(String plain) {
        if (key == null) throw new IllegalStateException("No encryption secret configured.");
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] sealed = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + sealed.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(sealed, 0, out, iv.length, sealed.length);
            return PREFIX + Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("Encryption failed.", error);
        }
    }

    /** Null when the value cannot be read with the current secret. */
    public String decrypt(String stored) {
        if (key == null || stored == null || !stored.startsWith(PREFIX)) return null;
        try {
            byte[] in = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, in, 0, IV_BYTES));
            return new String(cipher.doFinal(in, IV_BYTES, in.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException error) {
            return null;
        }
    }

    private static byte[] sha256(String secret) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException(error);
        }
    }
}
