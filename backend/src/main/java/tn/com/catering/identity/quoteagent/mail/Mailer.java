package tn.com.catering.identity.quoteagent.mail;

import java.util.List;

/** Sends one e-mail. Which transport (a back-office account, SMTP, Brevo, log only) is the server's business. */
public interface Mailer {

    void send(OutgoingMail mail);

    /** "gmail", "smtp", "brevo" or "log". */
    String transport();

    /** False when nothing would actually leave the server. */
    boolean deliversForReal();

    /** The address the e-mails leave from, when there is one. */
    default String from() { return null; }

    record OutgoingMail(List<String> to, String fromName, String replyTo, String subject, String text, String html,
                        List<Attachment> attachments) {

        public OutgoingMail {
            attachments = attachments == null ? List.of() : List.copyOf(attachments);
        }

        public OutgoingMail(List<String> to, String fromName, String replyTo, String subject, String text, String html) {
            this(to, fromName, replyTo, subject, text, html, List.of());
        }
    }

    record Attachment(String fileName, String contentType, byte[] content) {}

    class MailException extends RuntimeException {
        public MailException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
