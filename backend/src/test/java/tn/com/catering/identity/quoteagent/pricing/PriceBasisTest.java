package tn.com.catering.identity.quoteagent.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import tn.com.catering.identity.aiimport.PriceListRow;
import tn.com.catering.identity.quoteagent.pricing.PriceMatcher.PriceBasis;

/** What a printed price is for, decided against the site's price, on lines of the 2026 price list. */
class PriceBasisTest {

    private static PriceListRow row(String name, String price, Integer carton) {
        return new PriceListRow("Liste 2026", "liste.pdf", 1, 0, null, name, new BigDecimal(price),
                price.replace('.', ','), carton == null ? null : carton + " PIECES", carton);
    }

    @Test
    void theReadingNearestTheSitePriceWins() {
        // 73,000 is the ream of 500 sheets, not one sheet.
        PriceListRow ream = row("PAPIER CUISSON 40 cm x 500 FEUILLES/ 60 cm RAME", "73.000", null);
        assertThat(PriceMatcher.bestBasis(List.of(ream), 500, new BigDecimal("60.000"))).isEqualTo(PriceBasis.SOLD_UNIT);
        assertThat(PriceMatcher.soldUnitPrice(List.of(ream), PriceBasis.SOLD_UNIT, 500)).isEqualByComparingTo("73.000");

        // 14,000 is the packet of 50 picks.
        PriceListRow picks = row("Pics P 13cm", "14.000", 50);
        assertThat(PriceMatcher.soldUnitPrice(List.of(picks), PriceMatcher.bestBasis(List.of(picks), 50, new BigDecimal("14")), 50))
                .isEqualByComparingTo("14.000");

        // 0,400 is one glove; the site sells the box of 100.
        PriceListRow glove = row("Gant nitrile L/M/S", "0.400", 100);
        assertThat(PriceMatcher.bestBasis(List.of(glove), 100, new BigDecimal("54.800"))).isEqualTo(PriceBasis.PIECE);
        assertThat(PriceMatcher.soldUnitPrice(List.of(glove), PriceBasis.PIECE, 100)).isEqualByComparingTo("40.000");
    }

    @Test
    void aCupAndItsLidAreAddedUp() {
        PriceListRow cup = row("GOBELET PET 9OZ/255ML TRANSPARENT", "0.190", 1000);
        PriceListRow lid = row("COUVERCLE DOM PET 255ml/350ml/450ml SANS TROU", "0.095", 1000);
        assertThat(PriceMatcher.bestBasis(List.of(cup, lid), 50, new BigDecimal("14.250"))).isEqualTo(PriceBasis.PIECE);
        assertThat(PriceMatcher.soldUnitPrice(List.of(cup, lid), PriceBasis.PIECE, 50)).isEqualByComparingTo("14.250");
    }
}
