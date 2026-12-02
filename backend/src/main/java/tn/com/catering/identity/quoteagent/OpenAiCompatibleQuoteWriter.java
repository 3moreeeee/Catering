package tn.com.catering.identity.quoteagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Calls an OpenAI-compatible {@code /chat/completions} endpoint (Groq by
 * default) in JSON mode, so the answer parses without guessing.
 */
@Component
public class OpenAiCompatibleQuoteWriter implements QuoteWriterClient {

    private final QuoteAgentEnvironment env;
    private final ObjectMapper json;
    private final RestClient http;

    public OpenAiCompatibleQuoteWriter(QuoteAgentEnvironment env, ObjectMapper json, RestClient.Builder builder) {
        this.env = env;
        this.json = json;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(15));
        factory.setReadTimeout(Duration.ofSeconds(env.timeoutSeconds()));
        this.http = builder.clone().requestFactory(factory).build();
    }

    @Override
    public String completeJson(String model, String system, String user) {
        ObjectNode body = json.createObjectNode();
        body.put("model", model);
        body.put("temperature", 0.3);
        // Reasoning models (gpt-oss) spend part of the budget thinking: leave room.
        body.put("max_tokens", 3000);
        if (model.startsWith("openai/gpt-oss")) body.put("reasoning_effort", "low");
        body.putObject("response_format").put("type", "json_object");
        ArrayNode messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content", system);
        messages.addObject().put("role", "user").put("content", user);

        JsonNode response;
        try {
            response = http.post()
                    .uri(env.baseUrl() + "/chat/completions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + env.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (HttpStatusCodeException error) {
            throw new WriterException("Le modèle a répondu " + error.getStatusCode().value()
                    + summary(error.getResponseBodyAsString()), error);
        } catch (RestClientException error) {
            throw new WriterException("Le service IA ne répond pas.", error);
        }
        String text = response == null ? "" : response.path("choices").path(0).path("message").path("content").asText("");
        if (text.isBlank()) throw new WriterException("Le modèle a renvoyé une réponse vide.", null);
        return text;
    }

    private static String summary(String body) {
        if (body == null || body.isBlank()) return ".";
        String trimmed = body.replaceAll("\\s+", " ").trim();
        return " : " + (trimmed.length() > 200 ? trimmed.substring(0, 200) + "…" : trimmed);
    }
}
