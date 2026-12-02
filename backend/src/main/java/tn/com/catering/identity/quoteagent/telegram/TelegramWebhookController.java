package tn.com.catering.identity.quoteagent.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Where Telegram delivers the bot's messages and button taps. Public, but
 * Telegram sends back the secret given when the webhook was set; anything
 * else is ignored. Always answers 200 at once so Telegram does not resend.
 */
@RestController
public class TelegramWebhookController {

    private final TelegramService telegram;

    public TelegramWebhookController(TelegramService telegram) {
        this.telegram = telegram;
    }

    @PostMapping("/api/telegram/webhook")
    ResponseEntity<Void> update(@RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false) String secret,
                                @RequestBody JsonNode update) {
        if (secret != null && telegram.webhookSecretMatches(secret)) telegram.receive(update);
        return ResponseEntity.ok().build();
    }
}
