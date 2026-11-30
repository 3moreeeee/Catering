package tn.com.catering.identity.controlleurs;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tn.com.catering.identity.DTO.GuestQuoteRequest;
import tn.com.catering.identity.DTO.PageResponse;
import tn.com.catering.identity.DTO.QuoteResponse;
import tn.com.catering.identity.DTO.QuoteStatusRequest;
import tn.com.catering.identity.common.ApiException;
import tn.com.catering.identity.entities.QuoteStatus;
import tn.com.catering.identity.security.GuestQuoteThrottle;
import tn.com.catering.identity.services.CartService;
import tn.com.catering.identity.services.QuoteService;

@RestController
@RequestMapping("/api/quotes")
public class QuoteController {

    private final QuoteService quotes;
    private final CartService carts;
    private final GuestQuoteThrottle throttle;

    public QuoteController(QuoteService quotes, CartService carts, GuestQuoteThrottle throttle) {
        this.quotes = quotes;
        this.carts = carts;
        this.throttle = throttle;
    }

    /**
     * A demande de devis sent without an account. Open to everyone, so it is
     * throttled per address and refuses a filled honeypot. The answer carries
     * the reference the buyer quotes in correspondence.
     */
    @PostMapping("/guest")
    ResponseEntity<QuoteResponse> guest(HttpServletRequest http, @Valid @RequestBody GuestQuoteRequest request) {
        if (request.website() != null && !request.website().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_request", "Demande refusée.");
        }
        if (!throttle.tryAcquire(clientAddress(http))) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "too_many_requests",
                    "Trop de demandes envoyées : réessayez dans une heure ou appelez-nous.");
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(carts.submitGuest(request));
    }

    @GetMapping("/me")
    List<QuoteResponse> mine(Principal principal) {
        return quotes.mine(UUID.fromString(principal.getName()));
    }

    /**
     * Readable by its owner and by any administrator. The distinction is passed
     * to the service, which decides; the controller does not gate it, so the
     * ownership rule lives in one place.
     */
    @GetMapping("/{id}")
    QuoteResponse byId(Authentication authentication, @PathVariable UUID id) {
        return quotes.byId(UUID.fromString(authentication.getName()), isAdmin(authentication), id);
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    PageResponse<QuoteResponse> all(
            @RequestParam(required = false) QuoteStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int pageSize) {
        return quotes.all(status, page, pageSize);
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasRole('ADMIN')")
    QuoteResponse updateStatus(@PathVariable UUID id, @Valid @RequestBody QuoteStatusRequest request) {
        return quotes.updateStatus(id, request);
    }

    /** The visitor's address; behind Render's proxy it is the first forwarded hop. */
    private static String clientAddress(HttpServletRequest http) {
        String forwarded = http.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) return forwarded.split(",")[0].trim();
        return http.getRemoteAddr();
    }

    private static boolean isAdmin(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_ADMIN"::equals);
    }
}
