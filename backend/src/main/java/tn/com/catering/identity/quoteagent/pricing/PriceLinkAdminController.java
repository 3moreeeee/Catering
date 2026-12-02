package tn.com.catering.identity.quoteagent.pricing;

import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** "Prix des produits": each product's devis price, checked once by an administrator. */
@RestController
@RequestMapping("/api/admin/price-links")
@PreAuthorize("hasRole('ADMIN')")
public class PriceLinkAdminController {

    private final PriceLinkService links;

    public PriceLinkAdminController(PriceLinkService links) {
        this.links = links;
    }

    @GetMapping
    PriceLinkService.Overview overview() {
        return links.overview();
    }

    @GetMapping("/rows")
    List<PriceLinkService.RowView> rows(@RequestParam(required = false) String q) {
        return links.searchRows(q);
    }

    @PutMapping("/{productId}")
    PriceLinkService.Item decide(@PathVariable UUID productId, @Valid @RequestBody PriceLinkService.DecisionRequest request,
                                 Authentication authentication) {
        return links.decide(productId, request, authentication.getName());
    }

    @PostMapping("/confirm-sure")
    Map<String, Integer> confirmSure(Authentication authentication) {
        return Map.of("confirmed", links.confirmSure(authentication.getName()));
    }

    @GetMapping("/export")
    List<PriceLinkService.LinkExport> export() {
        return links.export();
    }

    @PostMapping("/import")
    PriceLinkService.ImportResult importLinks(@RequestBody @Valid @jakarta.validation.constraints.Size(max = 5000)
                                              List<PriceLinkService.LinkExport> entries,
                                              Authentication authentication) {
        return links.importLinks(entries, authentication.getName());
    }

    @PostMapping("/propose")
    PriceLinkService.Job propose(@RequestParam(defaultValue = "MISSING") PriceLinkService.Scope scope) {
        return links.propose(scope);
    }
}
