package tn.com.catering.identity.quoteagent;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tn.com.catering.identity.aiimport.PriceListRow;
import tn.com.catering.identity.entities.Product;
import tn.com.catering.identity.entities.Quote;
import tn.com.catering.identity.entities.QuoteLine;
import tn.com.catering.identity.quoteagent.pricing.PriceLinkState;
import tn.com.catering.identity.quoteagent.pricing.PriceMatcher;
import tn.com.catering.identity.quoteagent.pricing.ProductPriceLink;
import tn.com.catering.identity.quoteagent.pricing.ProductPriceLinkRepository;

/**
 * Prices every line of a demande from what an administrator checked in
 * "Prix des produits", and from nothing else: no guess, no model, no
 * catalogue price. A product paired with lines of the price-list PDF costs
 * those lines' prices as printed (the current PDF's, so a new edition
 * updates it), read on the basis the administrator confirmed (a piece, the
 * packet, or the lot sold); a product priced by hand costs that price;
 * anything else stays "à confirmer", with the reason shown.
 */
@Component
public class QuoteLinePricer {

    static final String NOT_CHECKED = "Prix pas encore vérifié : à faire dans « Prix des produits »";
    static final String LINE_GONE = "La ligne du PDF n'existe plus : à vérifier dans « Prix des produits »";
    static final String ON_REQUEST = "Prix sur demande";
    static final String MANUAL = "Prix fixé par l'administrateur ✓";

    private final ProductPriceLinkRepository links;
    private final PriceMatcher matcher;

    public QuoteLinePricer(ProductPriceLinkRepository links, PriceMatcher matcher) {
        this.links = links;
        this.matcher = matcher;
    }

    public void price(Quote quote) {
        Map<String, PriceListRow> rows = matcher.currentRowsByKey();
        for (QuoteLine line : quote.getLines()) {
            line.clearPrice();
            Product product = line.getProduct();
            Optional<ProductPriceLink> link = product == null ? Optional.empty() : links.findById(product.getId());
            PriceLinkState state = link.map(ProductPriceLink::getState).orElse(PriceLinkState.PENDING);
            switch (state) {
                case CONFIRMED -> {
                    List<PriceListRow> found = new ArrayList<>();
                    for (String key : link.get().getRowKeys()) {
                        PriceListRow row = rows.get(key);
                        if (row == null) {
                            found = null;
                            break;
                        }
                        found.add(row);
                    }
                    if (found == null || found.isEmpty()) {
                        line.setPriceSource(LINE_GONE);
                    } else {
                        // Pairings confirmed before the basis existed read it as the page shows it.
                        PriceMatcher.PriceBasis basis = link.get().getPriceBasis() != null
                                ? link.get().getPriceBasis()
                                : PriceMatcher.bestBasis(found, PriceMatcher.soldPieces(product), PriceMatcher.catalogPrice(product));
                        BigDecimal price = PriceMatcher.soldUnitPrice(found, basis, PriceMatcher.soldPieces(product));
                        line.applySoldUnitPrice(price, source(found));
                    }
                }
                case MANUAL -> line.applySoldUnitPrice(link.get().getManualPrice()
                        .multiply(BigDecimal.valueOf(PriceMatcher.soldPieces(product)))
                        .setScale(3, RoundingMode.HALF_UP), MANUAL);
                case ON_REQUEST -> line.setPriceSource(ON_REQUEST);
                default -> line.setPriceSource(NOT_CHECKED);
            }
        }
        quote.recomputeTotal();
    }

    private static String source(List<PriceListRow> rows) {
        StringBuilder text = new StringBuilder(PriceMatcher.describe(rows.get(0)));
        for (PriceListRow extra : rows.subList(1, rows.size())) {
            text.append(" + ").append(extra.getName()).append(" — ").append(extra.getPriceText());
        }
        String full = text.append(" ✓").toString();
        return full.length() > 300 ? full.substring(0, 298) + "…" : full;
    }
}
