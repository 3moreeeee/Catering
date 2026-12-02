package tn.com.catering.identity.quoteagent.mail;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Sends through Brevo's HTTPS API, which works where outgoing SMTP is blocked. */
class BrevoMailer implements Mailer {

    private final RestClient http;
    private final ObjectMapper json;
    private final String apiKey;
    private final String from;

    BrevoMailer(RestClient http, ObjectMapper json, String apiKey, String from) {
        this.http = http;
        this.json = json;
        this.apiKey = apiKey;
        this.from = from;
    }

    @Override
    public void send(OutgoingMail mail) {
        ObjectNode body = json.createObjectNode();
        body.putObject("sender").put("email", from).put("name", mail.fromName());
        ArrayNode to = body.putArray("to");
        mail.to().forEach(address -> to.addObject().put("email", address));
        if (mail.replyTo() != null && !mail.replyTo().isBlank()) body.putObject("replyTo").put("email", mail.replyTo());
        body.put("subject", mail.subject());
        body.put("textContent", mail.text());
        body.put("htmlContent", mail.html());
        if (!mail.attachments().isEmpty()) {
            ArrayNode files = body.putArray("attachment");
            for (Attachment file : mail.attachments()) {
                files.addObject().put("name", file.fileName())
                        .put("content", java.util.Base64.getEncoder().encodeToString(file.content()));
            }
        }
        try {
            http.post()
                    .uri("https://api.brevo.com/v3/smtp/email")
                    .header("api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpStatusCodeException error) {
            throw new Mailer.MailException("Brevo a répondu " + error.getStatusCode().value() + " : "
                    + error.getResponseBodyAsString().replaceAll("\\s+", " "), error);
        } catch (RestClientException error) {
            throw new Mailer.MailException("Brevo ne répond pas.", error);
        }
    }

    @Override
    public String transport() { return "brevo"; }

    @Override
    public boolean deliversForReal() { return true; }

    @Override
    public String from() { return from; }
}
