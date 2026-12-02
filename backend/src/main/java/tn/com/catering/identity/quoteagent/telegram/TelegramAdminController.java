package tn.com.catering.identity.quoteagent.telegram;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** "Agent devis › Telegram": the bot's token, and the phones linked to it. */
@RestController
@RequestMapping("/api/admin/quote-agent/telegram")
@PreAuthorize("hasRole('ADMIN')")
public class TelegramAdminController {

    public record TokenRequest(@NotBlank @Size(max = 120) String token) {}

    private final TelegramService telegram;

    public TelegramAdminController(TelegramService telegram) {
        this.telegram = telegram;
    }

    @GetMapping
    TelegramService.Status status() {
        return telegram.status();
    }

    @PutMapping
    TelegramService.Status saveToken(@Valid @RequestBody TokenRequest request) {
        return telegram.saveToken(request.token());
    }

    @DeleteMapping
    ResponseEntity<Void> remove() {
        telegram.removeBot();
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/link-code")
    TelegramService.LinkCode linkCode() {
        return telegram.linkCode();
    }

    @DeleteMapping("/chats/{chatId}")
    ResponseEntity<Void> unlink(@PathVariable long chatId) {
        telegram.unlink(chatId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/chats/{chatId}/test")
    ResponseEntity<Void> test(@PathVariable long chatId) {
        telegram.sendTest(chatId);
        return ResponseEntity.noContent().build();
    }
}
