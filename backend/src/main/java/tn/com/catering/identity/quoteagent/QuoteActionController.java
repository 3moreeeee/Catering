package tn.com.catering.identity.quoteagent;

import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What the buttons of the team's e-mail open, without signing in: the link's
 * token is the only authority, and it opens one demande only (see
 * {@link QuoteActionTokens}). Opening the link changes nothing, so a mail
 * scanner that follows it sends no devis; sending takes a POST from the page.
 */
@RestController
@RequestMapping("/api/quotes/actions/{token}")
public class QuoteActionController {

    private final QuoteAgentService agent;

    public QuoteActionController(QuoteAgentService agent) {
        this.agent = agent;
    }

    @GetMapping
    ResponseEntity<QuoteAgentDtos.ActionView> view(@PathVariable String token) {
        return noStore(agent.actionView(agent.quoteForLink(token)));
    }

    @GetMapping("/pdf")
    ResponseEntity<byte[]> pdf(@PathVariable String token) {
        UUID quoteId = agent.quoteForLink(token);
        QuoteDocument document = agent.pdf(quoteId);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.inline().filename(document.getFileName()).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Robots-Tag", "noindex")
                .body(document.getPdf());
    }

    @PostMapping("/send")
    ResponseEntity<QuoteAgentDtos.ActionView> send(@PathVariable String token) {
        return noStore(agent.sendFromLink(agent.quoteForLink(token)));
    }

    private static ResponseEntity<QuoteAgentDtos.ActionView> noStore(QuoteAgentDtos.ActionView view) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Robots-Tag", "noindex")
                .body(view);
    }
}
