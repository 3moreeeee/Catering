package tn.com.catering.identity.quoteagent.telegram;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * A Telegram conversation linked to the back office: an administrator's
 * phone. Only these chats receive the alerts and may act on a devis.
 */
@Entity
@Table(name = "telegram_chats")
public class TelegramChat {

    @Id
    @Column(name = "chat_id")
    private Long chatId;

    @Column(name = "display_name", length = 120)
    private String displayName;

    @Column(name = "linked_at", nullable = false)
    private Instant linkedAt = Instant.now();

    /** The devis whose changes this chat is typing, after "Modifier" or /edit. */
    @Column(name = "editing_quote_id")
    private UUID editingQuoteId;

    /** The last devis announced here: /edit without a reference means this one. */
    @Column(name = "last_quote_id")
    private UUID lastQuoteId;

    protected TelegramChat() {}

    public TelegramChat(Long chatId, String displayName) {
        this.chatId = chatId;
        this.displayName = displayName;
    }

    public Long getChatId() { return chatId; }
    public String getDisplayName() { return displayName; }
    public Instant getLinkedAt() { return linkedAt; }
    public UUID getEditingQuoteId() { return editingQuoteId; }
    public void setEditingQuoteId(UUID editingQuoteId) { this.editingQuoteId = editingQuoteId; }
    public UUID getLastQuoteId() { return lastQuoteId; }
    public void setLastQuoteId(UUID lastQuoteId) { this.lastQuoteId = lastQuoteId; }
}
