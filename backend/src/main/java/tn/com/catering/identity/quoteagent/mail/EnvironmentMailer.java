package tn.com.catering.identity.quoteagent.mail;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;

/**
 * The transport set in the server's environment, used when no account is
 * active in the back office.
 *
 * <ul>
 *   <li>{@code MAIL_TRANSPORT=smtp}: any SMTP server.</li>
 *   <li>{@code MAIL_TRANSPORT=brevo}: Brevo's HTTPS API, for hosts that block
 *       outgoing SMTP.</li>
 *   <li>anything else: nothing is sent, the e-mail is only written to the log.</li>
 * </ul>
 */
final class EnvironmentMailer {

    private static final Logger log = LoggerFactory.getLogger(EnvironmentMailer.class);

    private EnvironmentMailer() {}

    static Mailer build(String transport, String from, String host, int port, String username, String password,
                        String brevoKey, RestClient.Builder http, ObjectMapper json) {
        String chosen = transport == null ? "log" : transport.trim().toLowerCase();
        if (from == null || from.isBlank()) {
            if (!"log".equals(chosen)) log.warn("MAIL_FROM is empty: e-mails are only logged.");
            return new LogMailer();
        }
        if ("smtp".equals(chosen) && host != null && !host.isBlank()) {
            return SmtpMailer.create(host, port, username, password, from);
        }
        if ("brevo".equals(chosen) && brevoKey != null && !brevoKey.isBlank()) {
            return new BrevoMailer(http.build(), json, brevoKey.trim(), from.trim());
        }
        if (!"log".equals(chosen)) log.warn("Mail transport '{}' is not fully configured: e-mails are only logged.", chosen);
        return new LogMailer();
    }
}
