package tn.com.catering.identity.quoteagent;

import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tn.com.catering.identity.common.ApiException;
import tn.com.catering.identity.quoteagent.mail.MailAccountService;
import tn.com.catering.identity.quoteagent.mail.Mailer;
import tn.com.catering.identity.repositories.QuoteRepository;

/** The back office's side of the quote agent: its settings, and each devis's draft e-mail. */
@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasRole('ADMIN')")
public class QuoteAgentAdminController {

    private final QuoteAgentService agent;
    private final QuoteRepository quotes;
    private final MailAccountService accounts;

    public QuoteAgentAdminController(QuoteAgentService agent, QuoteRepository quotes, MailAccountService accounts) {
        this.agent = agent;
        this.quotes = quotes;
        this.accounts = accounts;
    }

    @GetMapping("/quote-agent/settings")
    QuoteAgentDtos.SettingsResponse settings() {
        return QuoteAgentDtos.SettingsResponse.of(agent.settings());
    }

    @PutMapping("/quote-agent/settings")
    QuoteAgentDtos.SettingsResponse updateSettings(@Valid @RequestBody QuoteAgentDtos.SettingsRequest request) {
        return QuoteAgentDtos.SettingsResponse.of(agent.updateSettings(request));
    }

    @GetMapping("/quote-agent/status")
    QuoteAgentDtos.StatusResponse status() {
        return agent.status();
    }

    @PostMapping("/quote-agent/test-email")
    ResponseEntity<Void> testEmail(@Valid @RequestBody QuoteAgentDtos.TestEmailRequest request) {
        try {
            agent.sendTest(request.to().strip());
        } catch (Mailer.MailException error) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "mail_failed", error.getMessage());
        }
        return ResponseEntity.noContent().build();
    }

    // ------------------------------------------------------- sending accounts

    @GetMapping("/quote-agent/mail-accounts")
    List<MailAccountService.AccountResponse> mailAccounts() {
        return accounts.list();
    }

    @PostMapping("/quote-agent/mail-accounts")
    @ResponseStatus(HttpStatus.CREATED)
    MailAccountService.AccountResponse addMailAccount(@Valid @RequestBody MailAccountService.AccountRequest request) {
        return accounts.create(request);
    }

    @PutMapping("/quote-agent/mail-accounts/{id}")
    MailAccountService.AccountResponse updateMailAccount(@PathVariable UUID id,
                                                         @Valid @RequestBody MailAccountService.AccountRequest request) {
        return accounts.update(id, request);
    }

    @DeleteMapping("/quote-agent/mail-accounts/{id}")
    ResponseEntity<Void> deleteMailAccount(@PathVariable UUID id) {
        accounts.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/quote-agent/mail-accounts/{id}/activate")
    List<MailAccountService.AccountResponse> activateMailAccount(@PathVariable UUID id) {
        return accounts.activate(id);
    }

    @PostMapping("/quote-agent/mail-accounts/{id}/test")
    MailAccountService.AccountResponse testMailAccount(@PathVariable UUID id,
                                                       @Valid @RequestBody QuoteAgentDtos.TestEmailRequest request) {
        return accounts.test(id, request.to().strip(), agent.settings().getSenderName());
    }

    // ------------------------------------------------------------- the drafts

    @GetMapping("/quotes/{id}/draft")
    QuoteAgentDtos.DraftResponse draft(@PathVariable UUID id) {
        return agent.draftResponse(quotes.findById(id).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "quote_not_found", "Devis introuvable.")));
    }

    @PutMapping("/quotes/{id}/draft")
    QuoteAgentDtos.DraftResponse saveDraft(@PathVariable UUID id, @Valid @RequestBody QuoteAgentDtos.DraftRequest request) {
        return agent.draftResponse(agent.saveDraft(id, request));
    }

    @PostMapping("/quotes/{id}/draft/regenerate")
    QuoteAgentDtos.DraftResponse regenerate(@PathVariable UUID id) {
        return agent.draftResponse(agent.regenerate(id));
    }

    // -------------------------------------------------------------- devis PDF

    @GetMapping("/quotes/{id}/devis")
    QuoteAgentDtos.DevisResponse devis(@PathVariable UUID id) {
        return agent.devis(id);
    }

    @PostMapping("/quotes/{id}/devis/pdf")
    QuoteAgentDtos.DevisResponse generatePdf(@PathVariable UUID id, @Valid @RequestBody QuoteAgentDtos.DevisRequest request) {
        return agent.generatePdf(id, request);
    }

    @GetMapping("/quotes/{id}/devis/pdf")
    ResponseEntity<byte[]> pdf(@PathVariable UUID id) {
        QuoteDocument document = agent.pdf(id);
        return ResponseEntity.ok()
                .contentType(org.springframework.http.MediaType.APPLICATION_PDF)
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                        org.springframework.http.ContentDisposition.inline().filename(document.getFileName()).build().toString())
                .header(org.springframework.http.HttpHeaders.CACHE_CONTROL, "no-store")
                .body(document.getPdf());
    }

    @PostMapping("/quotes/{id}/draft/send")
    QuoteAgentDtos.DraftResponse send(@PathVariable UUID id, @Valid @RequestBody QuoteAgentDtos.DraftRequest request) {
        return agent.draftResponse(agent.send(id, request));
    }
}
