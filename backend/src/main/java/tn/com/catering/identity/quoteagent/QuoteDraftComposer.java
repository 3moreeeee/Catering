package tn.com.catering.identity.quoteagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import org.springframework.stereotype.Component;
import tn.com.catering.identity.entities.Quote;
import tn.com.catering.identity.entities.QuoteLine;

/**
 * Writes the e-mail answering a demande de devis.
 *
 * <p>The figures are set by the server: the lines, the totals and the VAT are
 * a fixed block built from the priced quote. The model writes only the words
 * around it (subject, opening, closing) and is told not to state any figure,
 * so a wrong number can only come from a price list, never from the model.
 * Without a model, or when it fails, a plain template takes its place.
 */
@Component
public class QuoteDraftComposer {

    public record Draft(String subject, String body, String warning) {}

    private final QuoteWriterClient writer;
    private final QuoteAgentEnvironment env;
    private final ObjectMapper json;

    public QuoteDraftComposer(QuoteWriterClient writer, QuoteAgentEnvironment env, ObjectMapper json) {
        this.writer = writer;
        this.env = env;
        this.json = json;
    }

    public Draft compose(Quote quote, QuoteAgentSettings settings, String model) {
        return compose(quote, settings, model, false);
    }

    /**
     * The e-mail that goes with the devis PDF: the figures are in the
     * attachment, so the message only introduces it.
     */
    public Draft composeForAttachment(Quote quote, QuoteAgentSettings settings, String model) {
        return compose(quote, settings, model, true);
    }

    private Draft compose(Quote quote, QuoteAgentSettings settings, String model, boolean attached) {
        String figures = figures(quote, settings);
        String subject = "Votre devis " + quote.getReference() + " — " + settings.getSenderName();
        String intro = attached
                ? "Bonjour " + greetingName(quote) + ",\n\nMerci pour votre demande. Veuillez trouver ci-joint notre devis "
                  + quote.getReference() + " (PDF) pour les articles que vous avez sélectionnés."
                : "Bonjour " + greetingName(quote) + ",\n\nMerci pour votre demande. Voici notre proposition "
                  + "pour les articles que vous avez sélectionnés.";
        String closing = "Nous restons à votre disposition pour toute question, ou pour confirmer votre commande.\n\n"
                + "Cordialement,";
        String warning = null;

        if (env.aiConfigured()) {
            try {
                JsonNode answer = json.readTree(writer.completeJson(model, brief(settings, attached), facts(quote, figures)));
                subject = text(answer, "subject", subject);
                intro = text(answer, "intro", intro);
                closing = text(answer, "closing", closing);
            } catch (Exception error) {
                warning = "Rédaction IA indisponible (" + error.getMessage() + ") : modèle de base utilisé.";
            }
        } else {
            warning = "Aucune clé IA configurée : modèle de base utilisé.";
        }

        String body = intro.strip() + "\n\n" + (attached ? "" : figures + "\n\n") + closing.strip()
                + (settings.getSignature() == null || settings.getSignature().isBlank() ? "" : "\n" + settings.getSignature().strip());
        return new Draft(subject.strip(), body, warning);
    }

    private static String brief(QuoteAgentSettings settings, boolean attached) {
        String extra = settings.getInstructions() == null || settings.getInstructions().isBlank()
                ? ""
                : "\nConsignes de la société :\n" + settings.getInstructions().strip() + "\n";
        String figures = attached
                ? """
                  Le devis détaillé (articles, prix, totaux) est joint à l'e-mail en PDF : tu ne le recopies pas.

                  Règles :
                  - Français professionnel, chaleureux et bref. Vouvoiement.
                  - N'écris aucun prix, montant, total, pourcentage ni quantité : ils sont dans le PDF.
                  - Dis que le devis est « ci-joint », au format PDF, avec sa référence.
                  """
                : """
                  Le tableau des articles, des prix et des totaux est inséré par le système entre ton
                  introduction et ta conclusion : tu ne l'écris pas.

                  Règles :
                  - Français professionnel, chaleureux et bref. Vouvoiement.
                  - N'écris aucun prix, montant, total, pourcentage ni quantité : ils sont dans le tableau.
                  - Le tableau est dans le corps du message, juste après ton introduction : dis « ci-dessous »,
                    jamais « ci-joint » ni « en pièce jointe » (il n'y a aucune pièce jointe).
                  """;
        return """
                Tu rédiges, pour la Société Ferid Khemakhem (importateur et distributeur tunisien de produits
                alimentaires, d'emballages, d'hygiène et des sirops MONIN), la réponse par e-mail à une demande
                de devis d'un professionnel.
                """ + figures + """
                - Sépare la salutation du reste par un saut de ligne.
                - N'invente ni remise, ni délai, ni stock, ni condition qui n'est pas dans les faits.
                - N'écris jamais qu'un article est disponible, en stock ou livrable à une date : tu ne le
                  sais pas.
                - Si le client a laissé un message, réponds-y en une phrase, sans rien promettre.
                - Si des articles sont sans prix, dis que l'équipe les confirmera rapidement.
                - L'introduction commence par « Bonjour <prénom ou nom>, ». La conclusion finit par une
                  formule de politesse (la signature est ajoutée après).
                """ + extra + """

                Réponds uniquement en JSON :
                {"subject": "<objet, avec la référence du devis>", "intro": "<2 à 4 phrases>", "closing": "<1 à 3 phrases>"}
                """;
    }

    private static String facts(Quote quote, String figures) {
        StringBuilder facts = new StringBuilder();
        facts.append("Référence : ").append(quote.getReference()).append('\n');
        facts.append("Client : ").append(nullToDash(quote.getContactName()));
        if (quote.getCompanyName() != null) facts.append(", société ").append(quote.getCompanyName());
        facts.append('\n');
        if (quote.getDeliveryCity() != null) facts.append("Ville de livraison : ").append(quote.getDeliveryCity()).append('\n');
        if (quote.getMessage() != null) facts.append("Message du client : « ").append(quote.getMessage()).append(" »\n");
        long unpriced = quote.getLines().stream().filter(l -> l.getLineTotal() == null).count();
        facts.append("Articles sans prix : ").append(unpriced).append('\n');
        facts.append("\nTableau inséré (pour contexte, ne pas recopier) :\n").append(figures);
        return facts.toString();
    }

    /** The fixed block: one entry per line, then the totals. */
    static String figures(Quote quote, QuoteAgentSettings settings) {
        StringBuilder out = new StringBuilder("Votre demande ").append(quote.getReference()).append(" :\n");
        BigDecimal net = BigDecimal.ZERO;
        boolean missing = false;
        for (QuoteLine line : quote.getLines()) {
            out.append("\n• ").append(line.getProductName());
            if (line.getFormatValue() != null && !line.getProductName().contains(line.getFormatValue())) {
                out.append(" (").append(line.getFormatValue()).append(')');
            }
            out.append("\n  Quantité : ").append(quantity(line));
            if (line.getLineTotal() == null) {
                out.append("\n  Prix : à confirmer par notre équipe");
                missing = true;
            } else {
                out.append("\n  Prix : ").append(unitPrice(line)).append(" — total ").append(money(line.getLineTotal())).append(" HT");
                net = net.add(line.getLineTotal());
            }
        }
        BigDecimal rate = settings.getVatRate() == null ? BigDecimal.ZERO : settings.getVatRate();
        BigDecimal vat = net.multiply(rate).divide(BigDecimal.valueOf(100), 3, RoundingMode.HALF_UP);
        out.append("\n\nTotal HT : ").append(money(net));
        out.append("\nTVA ").append(rate.stripTrailingZeros().toPlainString()).append(" % : ").append(money(vat));
        out.append("\nTotal TTC : ").append(money(net.add(vat)));
        if (missing) out.append("\n(hors articles dont le prix reste à confirmer)");
        out.append("\n\nOffre valable ").append(settings.getValidityDays())
                .append(" jours, sous réserve de disponibilité. Livraison partout en Tunisie : modalités et délais confirmés avec vous.");
        return out.toString();
    }

    private static String quantity(QuoteLine line) {
        if (line.getPackQuantity() == null) return String.valueOf(line.getQuantity());
        return line.getQuantity() + (line.getQuantity() > 1 ? " lots" : " lot") + " de " + line.getPackQuantity()
                + " " + unitName(line.getUnitLabel(), line.getPackQuantity())
                + " (" + line.totalPieces() + " " + unitName(line.getUnitLabel(), line.totalPieces()) + ")";
    }

    private static String unitPrice(QuoteLine line) {
        if (line.getPackQuantity() == null) return money(line.getUnitPrice()) + " HT l'unité";
        String piece = line.getPiecePrice() == null ? "" : ", soit " + money(line.getPiecePrice()) + " par "
                + unitName(line.getUnitLabel(), 1);
        return money(line.getUnitPrice()) + " HT le lot" + piece;
    }

    /** The catalogue's unit codes in French, singular or plural. */
    static String unitName(String code, long count) {
        String singular = switch (code == null ? "piece" : code) {
            case "piece" -> "pièce";
            case "boite", "can" -> "boîte";
            default -> code;
        };
        if (count <= 1) return singular;
        return singular.endsWith("eau") ? singular + "x" : singular.endsWith("s") ? singular : singular + "s";
    }

    static String money(BigDecimal amount) {
        DecimalFormat format = new DecimalFormat("#,##0.000", DecimalFormatSymbols.getInstance(Locale.FRANCE));
        return format.format(amount.setScale(3, RoundingMode.HALF_UP)).replace(' ', ' ').replace(' ', ' ') + " TND";
    }

    private static String greetingName(Quote quote) {
        return quote.getContactName() == null || quote.getContactName().isBlank() ? "" : quote.getContactName().strip();
    }

    private static String text(JsonNode node, String field, String fallback) {
        String value = node.path(field).asText("");
        return value.isBlank() ? fallback : value;
    }

    private static String nullToDash(String value) {
        return value == null || value.isBlank() ? "—" : value;
    }
}
