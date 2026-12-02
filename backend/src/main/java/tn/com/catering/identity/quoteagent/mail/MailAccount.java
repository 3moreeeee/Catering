package tn.com.catering.identity.quoteagent.mail;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * A mailbox the quote agent can send from, added in the back office: a Gmail
 * address with its app password today, the company's own server tomorrow.
 * One account at most is active; the devis and the team's alerts leave from
 * it. The password is stored encrypted and never sent back to the browser.
 */
@Entity
@Table(name = "quote_agent_mail_accounts")
public class MailAccount {

    public static final String GMAIL_HOST = "smtp.gmail.com";

    @Id
    private UUID id = UUID.randomUUID();

    @Column(nullable = false, unique = true, length = 254)
    private String email;

    @Column(name = "smtp_host", nullable = false, length = 120)
    private String host = GMAIL_HOST;

    @Column(name = "smtp_port", nullable = false)
    private int port = 587;

    @Column(name = "password_cipher", nullable = false, length = 1000)
    private String passwordCipher;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Column(name = "last_test_at")
    private Instant lastTestAt;

    @Column(name = "last_test_ok")
    private Boolean lastTestOk;

    @Column(name = "last_test_error", length = 500)
    private String lastTestError;

    public UUID getId() { return id; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getHost() { return host; }
    public void setHost(String host) { this.host = host; }
    public int getPort() { return port; }
    public void setPort(int port) { this.port = port; }
    public String getPasswordCipher() { return passwordCipher; }
    public void setPasswordCipher(String passwordCipher) { this.passwordCipher = passwordCipher; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Instant getLastTestAt() { return lastTestAt; }
    public Boolean getLastTestOk() { return lastTestOk; }
    public String getLastTestError() { return lastTestError; }

    public void recordTest(boolean ok, String error) {
        this.lastTestAt = Instant.now();
        this.lastTestOk = ok;
        this.lastTestError = error;
    }

    public boolean isGmail() {
        return GMAIL_HOST.equalsIgnoreCase(host);
    }
}
