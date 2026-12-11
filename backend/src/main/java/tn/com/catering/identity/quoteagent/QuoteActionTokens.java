package tn.com.catering.identity.quoteagent;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The links in the team's e-mail that open one demande and send its devis
 * without signing in. A link names the demande and the moment it stops
 * working, sealed with an HMAC of the server's secret (MAIL_SECRET_KEY, else
 * the JWT secret): it cannot be guessed, changed, or used for another devis.
 * Sending is itself once only, so a link opened twice cannot send twice.
 */
@Component
public class QuoteActionTokens {

    /** How long the e-mail's buttons keep working. */
    public static final Duration VALIDITY = Duration.ofDays(30);

    private static final int MAC_BYTES = 18;
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final SecretKeySpec key;

    public QuoteActionTokens(@Value("${app.mail.secret-key:}") String mailSecret,
                             @Value("${app.jwt.secret:}") String jwtSecret) {
        String secret = mailSecret != null && !mailSecret.isBlank() ? mailSecret : jwtSecret;
        this.key = secret == null || secret.isBlank() ? null
                : new SecretKeySpec(sha256("quote-action|" + secret.trim()), "HmacSHA256");
    }

    public boolean available() {
        return key != null;
    }

    /** A link to this demande, valid until {@code expires}. */
    public String issue(UUID quoteId, Instant expires) {
        if (key == null) throw new IllegalStateException("No secret configured for the quote links.");
        byte[] body = ByteBuffer.allocate(24)
                .putLong(quoteId.getMostSignificantBits())
                .putLong(quoteId.getLeastSignificantBits())
                .putLong(expires.getEpochSecond())
                .array();
        return ENCODER.encodeToString(body) + "." + ENCODER.encodeToString(mac(body));
    }

    public String issue(UUID quoteId) {
        return issue(quoteId, Instant.now().plus(VALIDITY));
    }

    /** The demande a link opens, or empty when it is malformed, altered or expired. */
    public Optional<UUID> verify(String token, Instant now) {
        if (key == null || token == null || token.length() > 200) return Optional.empty();
        int dot = token.indexOf('.');
        if (dot <= 0) return Optional.empty();
        byte[] body;
        byte[] given;
        try {
            body = DECODER.decode(token.substring(0, dot));
            given = DECODER.decode(token.substring(dot + 1));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
        if (body.length != 24 || !MessageDigest.isEqual(mac(body), given)) return Optional.empty();
        ByteBuffer buffer = ByteBuffer.wrap(body);
        UUID quoteId = new UUID(buffer.getLong(), buffer.getLong());
        if (now.getEpochSecond() > buffer.getLong()) return Optional.empty();
        return Optional.of(quoteId);
    }

    private byte[] mac(byte[] body) {
        try {
            Mac hmac = Mac.getInstance("HmacSHA256");
            hmac.init(key);
            return Arrays.copyOf(hmac.doFinal(body), MAC_BYTES);
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException(error);
        }
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException(error);
        }
    }
}
