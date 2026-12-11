package tn.com.catering.identity.quoteagent;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The bottom of a devis, computed in one place for the PDF, the back office,
 * the team's e-mail and the page its link opens. The unit prices stay the
 * price list's; a discount for a faithful client comes off the whole: gross
 * total, minus the discount, gives the net total that the VAT is taken on.
 */
public record DevisTotals(
        BigDecimal gross,
        BigDecimal discountRate,
        BigDecimal discount,
        BigDecimal net,
        BigDecimal vatRate,
        BigDecimal vat,
        BigDecimal ttc) {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public static DevisTotals of(BigDecimal gross, BigDecimal discountRate, BigDecimal vatRate) {
        BigDecimal base = gross == null ? BigDecimal.ZERO : gross;
        BigDecimal rate = discountRate == null ? BigDecimal.ZERO : discountRate;
        BigDecimal vatPercent = vatRate == null ? BigDecimal.ZERO : vatRate;
        BigDecimal discount = base.multiply(rate).divide(HUNDRED, 3, RoundingMode.HALF_UP);
        BigDecimal net = base.subtract(discount);
        BigDecimal vat = net.multiply(vatPercent).divide(HUNDRED, 3, RoundingMode.HALF_UP);
        return new DevisTotals(base, rate, discount, net, vatPercent, vat, net.add(vat));
    }

    public boolean discounted() {
        return discountRate.signum() > 0;
    }

    /** "5", "2,5": the rate as it is printed. */
    public static String percent(BigDecimal rate) {
        return rate == null ? "0" : rate.stripTrailingZeros().toPlainString().replace('.', ',');
    }
}
