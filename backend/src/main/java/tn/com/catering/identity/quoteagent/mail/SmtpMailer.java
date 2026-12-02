package tn.com.catering.identity.quoteagent.mail;

import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.util.Properties;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;

/** Sends through an SMTP server: Gmail with an app password, or the company's own. */
class SmtpMailer implements Mailer {

    private final JavaMailSenderImpl sender;
    private final String from;
    private final String transport;

    SmtpMailer(JavaMailSenderImpl sender, String from, String transport) {
        this.sender = sender;
        this.from = from;
        this.transport = transport;
    }

    /** STARTTLS on 587, SSL on 465; the login is the address itself unless given. */
    static SmtpMailer create(String host, int port, String username, String password, String from) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(host.trim());
        sender.setPort(port);
        sender.setUsername(username == null || username.isBlank() ? from.trim() : username.trim());
        sender.setPassword(password);
        sender.setDefaultEncoding("UTF-8");
        Properties props = sender.getJavaMailProperties();
        props.put("mail.smtp.auth", "true");
        if (port == 465) props.put("mail.smtp.ssl.enable", "true");
        else props.put("mail.smtp.starttls.enable", "true");
        props.put("mail.smtp.connectiontimeout", "15000");
        props.put("mail.smtp.timeout", "20000");
        props.put("mail.smtp.writetimeout", "20000");
        String transport = MailAccount.GMAIL_HOST.equalsIgnoreCase(host.trim()) ? "gmail" : "smtp";
        return new SmtpMailer(sender, from.trim(), transport);
    }

    @Override
    public void send(OutgoingMail mail) {
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(new InternetAddress(from, mail.fromName(), "UTF-8"));
            helper.setTo(mail.to().toArray(String[]::new));
            if (mail.replyTo() != null && !mail.replyTo().isBlank()) helper.setReplyTo(mail.replyTo());
            helper.setSubject(mail.subject());
            helper.setText(mail.text(), mail.html());
            for (Attachment file : mail.attachments()) {
                helper.addAttachment(file.fileName(),
                        new org.springframework.core.io.ByteArrayResource(file.content()), file.contentType());
            }
            sender.send(message);
        } catch (org.springframework.mail.MailException | jakarta.mail.MessagingException | java.io.UnsupportedEncodingException error) {
            throw new Mailer.MailException(explain(error), error);
        }
    }

    @Override
    public String transport() { return transport; }

    @Override
    public boolean deliversForReal() { return true; }

    @Override
    public String from() { return from; }

    /** The usual failures, in words an administrator can act on. */
    private String explain(Exception error) {
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        String message = root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
        String all = (error.getMessage() + " " + message).toLowerCase();
        if (all.contains("535") || all.contains("authentication") || all.contains("username and password")) {
            return "gmail".equals(transport)
                    ? "Gmail refuse la connexion de " + from + " : utilisez un mot de passe d'application de 16 lettres "
                      + "(compte Google > Sécurité > Mots de passe des applications), pas le mot de passe habituel."
                    : "Le serveur refuse l'identifiant ou le mot de passe de " + from + ".";
        }
        if (root instanceof java.net.SocketTimeoutException || root instanceof java.net.ConnectException
                || all.contains("timed out") || all.contains("connection refused") || all.contains("couldn't connect")) {
            return "Impossible de joindre " + sender.getHost() + ":" + sender.getPort()
                    + " depuis le serveur (port bloqué par l'hébergeur ?).";
        }
        return "Envoi impossible : " + message;
    }
}
