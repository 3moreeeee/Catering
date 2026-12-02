package tn.com.catering.identity.quoteagent.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * The few calls of the Telegram Bot API the agent needs. Free, official,
 * and reachable from any server: https://core.telegram.org/bots/api
 */
@Component
public class TelegramClient {

    public static class TelegramException extends RuntimeException {
        public TelegramException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final String API = "https://api.telegram.org/bot";

    private final ObjectMapper json;
    private final RestClient http;

    public TelegramClient(ObjectMapper json, RestClient.Builder builder) {
        this.json = json;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(15));
        // Long polling waits up to 25 s for news.
        factory.setReadTimeout(Duration.ofSeconds(45));
        this.http = builder.clone().requestFactory(factory).build();
    }

    public ObjectNode body() {
        return json.createObjectNode();
    }

    /** The bot's @username; throws when the token is wrong. */
    public String getMe(String token) {
        return call(token, "getMe", body()).path("username").asText();
    }

    public void setWebhook(String token, String url, String secret) {
        ObjectNode body = body().put("url", url).put("secret_token", secret).put("drop_pending_updates", true);
        body.putArray("allowed_updates").add("message").add("callback_query");
        call(token, "setWebhook", body);
    }

    public void deleteWebhook(String token) {
        call(token, "deleteWebhook", body());
    }

    public JsonNode getUpdates(String token, long offset, int timeoutSeconds) {
        ObjectNode body = body().put("offset", offset).put("timeout", timeoutSeconds);
        body.putArray("allowed_updates").add("message").add("callback_query");
        return call(token, "getUpdates", body);
    }

    public void sendMessage(String token, long chatId, String html, JsonNode keyboard) {
        ObjectNode body = body().put("chat_id", chatId).put("text", html).put("parse_mode", "HTML");
        body.putObject("link_preview_options").put("is_disabled", true);
        if (keyboard != null) body.set("reply_markup", keyboard);
        call(token, "sendMessage", body);
    }

    public void sendDocument(String token, long chatId, String fileName, byte[] content, String captionHtml,
                             JsonNode keyboard) {
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("chat_id", String.valueOf(chatId));
        form.add("caption", captionHtml);
        form.add("parse_mode", "HTML");
        if (keyboard != null) form.add("reply_markup", keyboard.toString());
        form.add("document", new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return fileName;
            }
        });
        try {
            JsonNode response = http.post().uri(API + token + "/sendDocument")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            check(response, "sendDocument");
        } catch (HttpStatusCodeException error) {
            throw new TelegramException(describe(error), error);
        } catch (RestClientException error) {
            throw new TelegramException("Telegram ne répond pas.", error);
        }
    }

    public void answerCallback(String token, String callbackId, String text) {
        ObjectNode body = body().put("callback_query_id", callbackId);
        if (text != null) body.put("text", text);
        try {
            call(token, "answerCallbackQuery", body);
        } catch (TelegramException ignored) {
            // Only the little spinner on the button: never worth failing for.
        }
    }

    private JsonNode call(String token, String method, ObjectNode body) {
        try {
            JsonNode response = http.post().uri(API + token + "/" + method)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
            return check(response, method);
        } catch (HttpStatusCodeException error) {
            throw new TelegramException(describe(error), error);
        } catch (RestClientException error) {
            throw new TelegramException("Telegram ne répond pas.", error);
        }
    }

    private static JsonNode check(JsonNode response, String method) {
        if (response == null || !response.path("ok").asBoolean(false)) {
            String why = response == null ? "réponse vide" : response.path("description").asText("erreur inconnue");
            throw new TelegramException("Telegram a refusé " + method + " : " + why, null);
        }
        return response.path("result");
    }

    private String describe(HttpStatusCodeException error) {
        try {
            String description = json.readTree(error.getResponseBodyAsString()).path("description").asText("");
            if (error.getStatusCode().value() == 401 || error.getStatusCode().value() == 404) {
                return "Telegram ne reconnaît pas ce code de bot : vérifiez-le dans @BotFather.";
            }
            return "Telegram a répondu " + error.getStatusCode().value() + (description.isBlank() ? "." : " : " + description);
        } catch (Exception unreadable) {
            return "Telegram a répondu " + error.getStatusCode().value() + ".";
        }
    }
}
