package tn.com.catering.identity.quoteagent.mail;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * The quote agent's mailer: the account ticked in the back office when there
 * is one, otherwise whatever the server's environment configures.
 */
@Component
public class RoutingMailer implements Mailer {

    private final MailAccountRepository accounts;
    private final SecretCipher cipher;
    private final Mailer fallback;

    public RoutingMailer(
            MailAccountRepository accounts,
            SecretCipher cipher,
            @Value("${app.mail.transport:log}") String transport,
            @Value("${app.mail.from:}") String from,
            @Value("${app.mail.smtp.host:}") String host,
            @Value("${app.mail.smtp.port:587}") int port,
            @Value("${app.mail.smtp.username:}") String username,
            @Value("${app.mail.smtp.password:}") String password,
            @Value("${app.mail.brevo.api-key:}") String brevoKey,
            RestClient.Builder http,
            ObjectMapper json) {
        this.accounts = accounts;
        this.cipher = cipher;
        this.fallback = EnvironmentMailer.build(transport, from, host, port, username, password, brevoKey, http, json);
    }

    @Override
    public void send(OutgoingMail mail) {
        current().send(mail);
    }

    @Override
    public String transport() { return current().transport(); }

    @Override
    public boolean deliversForReal() { return current().deliversForReal(); }

    @Override
    public String from() { return current().from(); }

    private Mailer current() {
        Optional<MailAccount> active = accounts.findFirstByActiveTrue();
        return active.isPresent() ? forAccount(active.get(), cipher) : fallback;
    }

    /** A mailer for one account; the password is decrypted only for the time of the send. */
    static Mailer forAccount(MailAccount account, SecretCipher cipher) {
        return new Mailer() {
            @Override
            public void send(OutgoingMail mail) {
                String password = cipher.decrypt(account.getPasswordCipher());
                if (password == null) {
                    throw new MailException("Le mot de passe de " + account.getEmail()
                            + " ne peut plus être lu par le serveur : saisissez-le à nouveau dans Agent devis.", null);
                }
                SmtpMailer.create(account.getHost(), account.getPort(), null, password, account.getEmail()).send(mail);
            }

            @Override
            public String transport() { return account.isGmail() ? "gmail" : "smtp"; }

            @Override
            public boolean deliversForReal() { return true; }

            @Override
            public String from() { return account.getEmail(); }
        };
    }
}
