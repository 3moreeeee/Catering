package tn.com.catering.identity.quoteagent;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The quote agent's environment: the AI provider (any OpenAI-compatible
 * endpoint, Groq by default) and the storefront address used in notification
 * links. The key never leaves the server.
 */
@Component
public class QuoteAgentEnvironment {

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final int timeoutSeconds;
    private final String publicUrl;
    private final boolean async;

    public QuoteAgentEnvironment(
            @Value("${app.quote-agent.ai.base-url:https://api.groq.com/openai/v1}") String baseUrl,
            @Value("${app.quote-agent.ai.api-key:}") String apiKey,
            @Value("${app.quote-agent.ai.model:openai/gpt-oss-120b}") String model,
            @Value("${app.quote-agent.ai.timeout-seconds:60}") int timeoutSeconds,
            @Value("${app.quote-agent.public-url:https://catering-red-sigma.vercel.app}") String publicUrl,
            @Value("${app.quote-agent.async:true}") boolean async) {
        this.baseUrl = trimSlash(baseUrl);
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model == null ? "" : model.trim();
        this.timeoutSeconds = Math.max(10, timeoutSeconds);
        this.publicUrl = trimSlash(publicUrl);
        this.async = async;
    }

    /** Without a key the agent still drafts, from a fixed template. */
    public boolean aiConfigured() {
        return !baseUrl.isEmpty() && !apiKey.isEmpty() && !model.isEmpty();
    }

    public String baseUrl() { return baseUrl; }
    public String apiKey() { return apiKey; }
    public String model() { return model; }
    public int timeoutSeconds() { return timeoutSeconds; }
    public String publicUrl() { return publicUrl; }
    /** Off in tests, so a submission is drafted before the request returns. */
    public boolean async() { return async; }

    private static String trimSlash(String value) {
        String v = value == null ? "" : value.trim();
        return v.endsWith("/") ? v.substring(0, v.length() - 1) : v;
    }
}
