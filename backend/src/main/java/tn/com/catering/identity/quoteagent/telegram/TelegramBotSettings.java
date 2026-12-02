package tn.com.catering.identity.quoteagent.telegram;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * The Telegram bot the back office alerts through: its token, stored
 * encrypted, its public name, and the secret Telegram sends back on every
 * webhook call. One row, id 1.
 */
@Entity
@Table(name = "telegram_bot")
public class TelegramBotSettings {

    public static final long SINGLETON = 1L;

    @Id
    private Long id = SINGLETON;

    @Column(name = "token_cipher", nullable = false, length = 1000)
    private String tokenCipher;

    @Column(name = "bot_username", nullable = false, length = 64)
    private String botUsername;

    @Column(name = "webhook_secret", nullable = false, length = 64)
    private String webhookSecret;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public String getTokenCipher() { return tokenCipher; }
    public void setTokenCipher(String tokenCipher) { this.tokenCipher = tokenCipher; }
    public String getBotUsername() { return botUsername; }
    public void setBotUsername(String botUsername) { this.botUsername = botUsername; }
    public String getWebhookSecret() { return webhookSecret; }
    public void setWebhookSecret(String webhookSecret) { this.webhookSecret = webhookSecret; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
