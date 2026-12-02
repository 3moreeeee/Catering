package tn.com.catering.identity.quoteagent;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * The quote agent's parameters, edited in the back office ("Agent devis").
 * There is one row, id 1. Secrets (the AI key, the mail password) are not
 * here: they stay in the server's environment.
 */
@Entity
@Table(name = "quote_agent_settings")
public class QuoteAgentSettings {

    public static final long SINGLETON = 1L;

    @Id
    private Long id = SINGLETON;

    /** When off, a new demande de devis gets no draft and no notification. */
    @Column(nullable = false)
    private boolean enabled = true;

    /** Who is told a new demande has a draft waiting, comma separated. */
    @Column(name = "notify_emails", length = 1000)
    private String notifyEmails;

    @Column(name = "sender_name", length = 120)
    private String senderName = "Société Ferid Khemakhem";

    /** Where the client's answer goes when they reply to the devis. */
    @Column(name = "reply_to", length = 254)
    private String replyTo;

    @Column(length = 2000)
    private String signature = "Le service commercial\nSociété Ferid Khemakhem\n+216 71 557 548";

    /** Free instructions for the tone and content, added to the agent's brief. */
    @Column(length = 2000)
    private String instructions;

    @Column(name = "validity_days", nullable = false)
    private int validityDays = 15;

    /** VAT added to the list prices, which are before tax (HT). */
    @Column(name = "vat_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal vatRate = new BigDecimal("19.00");

    /** Overrides the environment's model when set, so it can change without a redeploy. */
    @Column(length = 120)
    private String model;

    @Column(name = "updated_at")
    private Instant updatedAt;

    public Long getId() { return id; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getNotifyEmails() { return notifyEmails; }
    public void setNotifyEmails(String notifyEmails) { this.notifyEmails = notifyEmails; }
    public String getSenderName() { return senderName; }
    public void setSenderName(String senderName) { this.senderName = senderName; }
    public String getReplyTo() { return replyTo; }
    public void setReplyTo(String replyTo) { this.replyTo = replyTo; }
    public String getSignature() { return signature; }
    public void setSignature(String signature) { this.signature = signature; }
    public String getInstructions() { return instructions; }
    public void setInstructions(String instructions) { this.instructions = instructions; }
    public int getValidityDays() { return validityDays; }
    public void setValidityDays(int validityDays) { this.validityDays = validityDays; }
    public BigDecimal getVatRate() { return vatRate; }
    public void setVatRate(BigDecimal vatRate) { this.vatRate = vatRate; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
