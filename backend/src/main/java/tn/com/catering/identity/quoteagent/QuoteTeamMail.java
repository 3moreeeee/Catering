package tn.com.catering.identity.quoteagent;

import java.math.BigDecimal;
import tn.com.catering.identity.entities.Quote;
import tn.com.catering.identity.entities.QuoteDraftStatus;

/**
 * The e-mail that tells the team a demande de devis has arrived: who asked,
 * every line with its price from the PDF, the totals, the e-mail ready for the
 * client, and two buttons. "Envoyer au client" opens the devis on the site,
 * where one more click sends it; "Modifier" opens it in the back office.
 * The devis PDF travels as an attachment. Nothing reaches the client from
 * this e-mail alone.
 */
final class QuoteTeamMail {

    record Content(String subject, String text, String html) {}

    private static final String INK = "#1d2a24";
    private static final String MUTED = "#5f6b65";
    private static final String GREEN = "#1f8a4c";
    private static final String ORANGE = "#e06a00";
    private static final String LINE = "#e4e7e5";

    private QuoteTeamMail() {}

    static Content compose(Quote quote, QuoteAgentDtos.DevisResponse devis, String sendUrl, String adminUrl) {
        boolean ready = quote.getDraftStatus() == QuoteDraftStatus.READY;
        String subject = "Nouvelle demande de devis " + quote.getReference()
                + (ready ? " — à valider" : " — à compléter");
        return new Content(subject, text(quote, devis, ready, sendUrl, adminUrl), html(quote, devis, ready, sendUrl, adminUrl));
    }

    // ------------------------------------------------------------------ text

    private static String text(Quote quote, QuoteAgentDtos.DevisResponse devis, boolean ready, String sendUrl,
                               String adminUrl) {
        StringBuilder out = new StringBuilder();
        out.append("Nouvelle demande de devis ").append(quote.getReference()).append("\n\n");
        out.append("Client : ").append(who(quote)).append("\n");
        out.append("Matricule fiscal : ").append(orDash(quote.getTaxId())).append("\n");
        out.append("E-mail : ").append(quote.getContactEmail()).append("\n");
        out.append("Téléphone : ").append(orDash(quote.getContactPhone())).append("\n");
        if (present(quote.getDeliveryCity())) out.append("Ville : ").append(quote.getDeliveryCity()).append("\n");
        if (present(quote.getMessage())) out.append("Message : ").append(quote.getMessage().strip()).append("\n");
        out.append("\nArticles :\n");
        int n = 1;
        for (QuoteAgentDtos.DevisLine line : devis.lines()) {
            out.append(n++).append(". ").append(line.name());
            if (present(line.formatValue())) out.append(" (").append(line.formatValue()).append(")");
            out.append(" x ").append(line.quantity()).append(" : ");
            out.append(line.lineTotal() == null ? "prix à confirmer" : QuoteDraftComposer.money(line.lineTotal()));
            out.append("\n");
        }
        if (discounted(devis)) {
            out.append("\nTotal HT brut : ").append(QuoteDraftComposer.money(devis.grossHt())).append("\n");
            out.append("Remise ").append(DevisTotals.percent(devis.discountRate())).append(" % : - ")
                    .append(QuoteDraftComposer.money(devis.discount())).append("\n");
            out.append("Total HT net : ").append(QuoteDraftComposer.money(devis.totalHt())).append("\n");
        } else {
            out.append("\nTotal HT : ").append(QuoteDraftComposer.money(devis.totalHt())).append("\n");
        }
        out.append("TVA ").append(rate(devis.vatRate())).append(" % : ").append(QuoteDraftComposer.money(devis.vat())).append("\n");
        out.append("Total TTC : ").append(QuoteDraftComposer.money(devis.totalTtc())).append("\n\n");
        out.append(state(quote, devis, ready)).append("\n\n");
        if (sendUrl != null && ready && !devis.hasUnpricedLines()) {
            out.append("Envoyer le devis au client : ").append(sendUrl).append("\n");
        }
        out.append("Modifier le devis : ").append(adminUrl).append("\n");
        return out.toString();
    }

    // ------------------------------------------------------------------ html

    private static String html(Quote quote, QuoteAgentDtos.DevisResponse devis, boolean ready, String sendUrl,
                               String adminUrl) {
        StringBuilder h = new StringBuilder();
        h.append("<div style=\"background:#f4f6f5;padding:24px 12px;font-family:Arial,Helvetica,sans-serif;color:")
                .append(INK).append("\">");
        h.append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"max-width:680px;"
                + "margin:0 auto;background:#ffffff;border-radius:12px;border:1px solid ").append(LINE).append("\">");

        // Title
        h.append("<tr><td style=\"padding:24px 28px 8px\">");
        h.append("<div style=\"font-size:13px;color:").append(MUTED).append(";text-transform:uppercase;letter-spacing:.06em\">"
                + "Nouvelle demande de devis</div>");
        h.append("<div style=\"font-size:24px;font-weight:bold;margin-top:4px\">").append(esc(quote.getReference())).append("</div>");
        h.append("</td></tr>");

        // Client
        h.append("<tr><td style=\"padding:8px 28px 4px\"><table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\" "
                + "style=\"font-size:15px;line-height:1.6\">");
        row(h, "Client", esc(who(quote)));
        row(h, "Matricule fiscal", esc(orDash(quote.getTaxId())));
        row(h, "E-mail", "<a href=\"mailto:" + esc(quote.getContactEmail()) + "\" style=\"color:" + GREEN + "\">"
                + esc(quote.getContactEmail()) + "</a>");
        row(h, "Téléphone", esc(orDash(quote.getContactPhone())));
        if (present(quote.getDeliveryCity())) row(h, "Ville", esc(quote.getDeliveryCity()));
        h.append("</table>");
        if (present(quote.getMessage())) {
            h.append("<div style=\"margin-top:10px;padding:10px 14px;background:#f7f8f7;border-radius:8px;font-size:14px;"
                    + "line-height:1.5\"><b>Message du client :</b><br>").append(multiline(quote.getMessage().strip()))
                    .append("</div>");
        }
        h.append("</td></tr>");

        // Lines
        h.append("<tr><td style=\"padding:18px 28px 0\">");
        h.append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"font-size:14px;"
                + "border-collapse:collapse\">");
        h.append("<tr style=\"color:").append(MUTED).append(";font-size:12px;text-transform:uppercase\">")
                .append(th("Produit", "left")).append(th("Qté", "center")).append(th("Prix unitaire HT", "right"))
                .append(th("Total HT", "right")).append("</tr>");
        for (QuoteAgentDtos.DevisLine line : devis.lines()) {
            boolean priced = line.lineTotal() != null;
            h.append("<tr>");
            h.append(td("<b>" + esc(line.name()) + "</b>" + (present(line.formatValue())
                    ? "<br><span style=\"color:" + MUTED + ";font-size:13px\">" + esc(line.formatValue()) + "</span>" : ""), "left"));
            h.append(td(String.valueOf(line.quantity()), "center"));
            h.append(td(priced ? QuoteDraftComposer.money(line.unitPrice()) : notPriced(), "right"));
            h.append(td(priced ? "<b>" + QuoteDraftComposer.money(line.lineTotal()) + "</b>" : notPriced(), "right"));
            h.append("</tr>");
        }
        h.append("</table></td></tr>");

        // Totals
        h.append("<tr><td style=\"padding:10px 28px 0\"><table role=\"presentation\" width=\"100%\" cellpadding=\"0\" "
                + "cellspacing=\"0\" style=\"font-size:15px\">");
        if (discounted(devis)) {
            total(h, "Total HT brut", QuoteDraftComposer.money(devis.grossHt()), false);
            total(h, "Remise " + DevisTotals.percent(devis.discountRate()) + " %",
                    "- " + QuoteDraftComposer.money(devis.discount()), false);
            total(h, "Total HT net", QuoteDraftComposer.money(devis.totalHt()), false);
        } else {
            total(h, "Total HT", QuoteDraftComposer.money(devis.totalHt()), false);
        }
        total(h, "TVA " + rate(devis.vatRate()) + " %", QuoteDraftComposer.money(devis.vat()), false);
        total(h, "Total TTC", QuoteDraftComposer.money(devis.totalTtc()), true);
        h.append("</table></td></tr>");

        // State
        boolean canSend = sendUrl != null && ready && !devis.hasUnpricedLines();
        h.append("<tr><td style=\"padding:18px 28px 0\"><div style=\"padding:12px 14px;border-radius:8px;font-size:14px;"
                + "line-height:1.5;background:").append(canSend ? "#eaf6ef" : "#fff3e8").append(";color:")
                .append(canSend ? GREEN : ORANGE).append("\">").append(esc(state(quote, devis, ready))).append("</div></td></tr>");

        // Buttons
        h.append("<tr><td style=\"padding:20px 28px 6px\">");
        if (canSend) {
            h.append(button(sendUrl, "✅ Envoyer le devis au client", GREEN, "#ffffff"));
            h.append("<span style=\"display:inline-block;width:10px\"></span>");
        }
        h.append(button(adminUrl, "✏️ Modifier", "#ffffff", INK));
        h.append("<div style=\"font-size:12px;color:").append(MUTED).append(";margin-top:10px;line-height:1.5\">")
                .append(canSend ? "Le bouton ouvre le devis sur le site : un dernier clic l'envoie au client, avec le PDF. "
                        + "Le lien fonctionne 30 jours. Ne transférez pas cet e-mail."
                        : "Corrigez le devis dans l'administration, puis envoyez-le de là.")
                .append("</div></td></tr>");

        // E-mail for the client
        if (present(quote.getDraftBody())) {
            h.append("<tr><td style=\"padding:18px 28px 0\">");
            h.append("<div style=\"font-size:12px;color:").append(MUTED).append(";text-transform:uppercase;"
                    + "letter-spacing:.06em;margin-bottom:6px\">E-mail prévu pour le client</div>");
            h.append("<div style=\"border:1px solid ").append(LINE).append(";border-radius:8px;padding:12px 14px;font-size:14px;"
                    + "line-height:1.55\"><b>Objet : ").append(esc(orDash(quote.getDraftSubject()))).append("</b><br><br>")
                    .append(multiline(quote.getDraftBody())).append("</div>");
            h.append("</td></tr>");
        }

        h.append("<tr><td style=\"padding:18px 28px 24px;font-size:12px;color:").append(MUTED).append("\">")
                .append(present(devis.pdfFile()) ? "Le devis PDF (" + esc(devis.pdfFile()) + ") est en pièce jointe." : "")
                .append("</td></tr>");
        h.append("</table></div>");
        return h.toString();
    }

    // --------------------------------------------------------------- helpers

    static String state(Quote quote, QuoteAgentDtos.DevisResponse devis, boolean ready) {
        if (!ready) {
            return "L'agent n'a pas pu préparer la réponse" + (present(quote.getDraftError())
                    ? " (" + quote.getDraftError() + ")" : "") + ". Ouvrez « Modifier » pour la compléter.";
        }
        if (devis.hasUnpricedLines()) {
            return "Certains prix sont à confirmer : complétez-les avec « Modifier » avant d'envoyer le devis.";
        }
        return "Tous les prix viennent de la liste de prix. Vérifiez le devis, puis envoyez-le au client.";
    }

    private static boolean discounted(QuoteAgentDtos.DevisResponse devis) {
        return devis.discountRate() != null && devis.discountRate().signum() > 0;
    }

    private static void row(StringBuilder h, String label, String value) {
        h.append("<tr><td style=\"color:").append(MUTED).append(";padding-right:14px;vertical-align:top\">")
                .append(label).append("</td><td>").append(value).append("</td></tr>");
    }

    private static String th(String label, String align) {
        return "<th style=\"text-align:" + align + ";padding:8px 6px;border-bottom:2px solid " + LINE
                + ";font-weight:normal\">" + label + "</th>";
    }

    private static String td(String content, String align) {
        return "<td style=\"text-align:" + align + ";padding:10px 6px;border-bottom:1px solid " + LINE
                + ";vertical-align:top\">" + content + "</td>";
    }

    private static void total(StringBuilder h, String label, String amount, boolean strong) {
        String weight = strong ? "font-weight:bold;font-size:17px;" : "";
        h.append("<tr><td style=\"text-align:right;padding:4px 6px;color:").append(strong ? INK : MUTED).append(";")
                .append(weight).append("\">").append(esc(label)).append("</td><td style=\"text-align:right;padding:4px 6px;"
                + "width:160px;").append(weight).append("\">").append(amount).append("</td></tr>");
    }

    private static String button(String url, String label, String background, String color) {
        return "<a href=\"" + esc(url) + "\" style=\"display:inline-block;padding:13px 22px;border-radius:8px;background:"
                + background + ";color:" + color + ";text-decoration:none;font-weight:bold;font-size:15px;border:2px solid "
                + (background.equals("#ffffff") ? LINE : background) + ";margin-bottom:8px\">" + label + "</a>";
    }

    private static String notPriced() {
        return "<span style=\"color:" + ORANGE + ";font-weight:bold\">à confirmer</span>";
    }

    private static String who(Quote quote) {
        return present(quote.getCompanyName())
                ? quote.getCompanyName() + (present(quote.getContactName()) ? " (" + quote.getContactName() + ")" : "")
                : orDash(quote.getContactName());
    }

    private static String rate(BigDecimal rate) {
        return rate == null ? "0" : rate.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }

    private static String orDash(String value) {
        return present(value) ? value : "—";
    }

    private static String multiline(String value) {
        return esc(value).replace("\n", "<br>");
    }

    private static String esc(String value) {
        return value == null ? "" : org.springframework.web.util.HtmlUtils.htmlEscape(value);
    }
}
