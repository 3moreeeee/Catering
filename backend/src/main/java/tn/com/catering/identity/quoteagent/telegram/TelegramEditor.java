package tn.com.catering.identity.quoteagent.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import tn.com.catering.identity.quoteagent.QuoteAgentDtos;
import tn.com.catering.identity.quoteagent.QuoteWriterClient;

/**
 * Turns what an administrator types in Telegram ("la combinaison à 15,500,
 * la moutarde 3 lots, TVA 7") into changes of the devis. The model only
 * reads the sentence; the numbers it returns are the administrator's own,
 * and the bot shows every change it made before anything is sent.
 */
@Component
public class TelegramEditor {

    /** The devis to draw again, and what to do to the e-mail; a question when the sentence was not understood. */
    public record Edit(QuoteAgentDtos.DevisRequest request, String emailInstruction, String question) {}

    private final QuoteWriterClient writer;
    private final ObjectMapper json;

    public TelegramEditor(QuoteWriterClient writer, ObjectMapper json) {
        this.writer = writer;
        this.json = json;
    }

    public Edit interpret(QuoteAgentDtos.DevisResponse devis, String instruction, String model) {
        StringBuilder facts = new StringBuilder("Devis ").append(devis.reference()).append("\n\nLignes :\n");
        for (int i = 0; i < devis.lines().size(); i++) {
            QuoteAgentDtos.DevisLine line = devis.lines().get(i);
            facts.append(i + 1).append(". ").append(line.name())
                    .append(" | quantité ").append(line.quantity())
                    .append(line.packQuantity() == null ? " (à l'unité)" : " lot(s) de " + line.packQuantity())
                    .append(" | prix HT ").append(line.unitPrice() == null ? "à confirmer"
                            : line.unitPrice().toPlainString() + (line.packQuantity() == null ? " l'unité" : " le lot"))
                    .append('\n');
        }
        facts.append("\nTVA : ").append(devis.vatRate().stripTrailingZeros().toPlainString()).append(" %")
                .append("\nValidité : ").append(devis.validityDays()).append(" jours")
                .append("\nNote : ").append(devis.notes() == null ? "aucune" : devis.notes())
                .append("\n\nDemande de l'administrateur : « ").append(instruction.strip()).append(" »");

        JsonNode answer;
        try {
            answer = json.readTree(writer.completeJson(model, """
                    Tu aides un administrateur à corriger un devis depuis son téléphone. On te donne les lignes
                    numérotées, les conditions et sa demande en langage libre (français, arabe tunisien ou
                    anglais). Traduis-la en modifications. Ne change que ce qui est demandé, n'invente rien.

                    - Les prix sont en dinars (TND) hors taxes ; écris-les en nombre décimal (« 15,500 » → 15.5).
                    - Sur une ligne vendue par lot, un prix est celui d'un lot, sauf si l'administrateur parle
                      de la pièce, de l'unité ou du pot : mets-le alors dans pricePerPiece.
                    - « à confirmer », « sans prix », « enlève le prix » → toConfirm: true.
                    - Une demande sur le texte de l'e-mail (plus court, ajouter une phrase, ton…) va dans
                      email, en une consigne courte.
                    - Si tu ne comprends pas, ou si la ligne visée est ambiguë, mets understood à false et
                      pose une question courte en français.

                    Réponds uniquement en JSON, en omettant ce qui ne change pas :
                    {"understood": true,
                     "lines": [{"line": 2, "name": "...", "quantity": 3, "unitPrice": 15.5, "pricePerPiece": 0.12, "toConfirm": false}],
                     "vatRate": 19, "validityDays": 30, "notes": "...", "email": "...", "question": "..."}
                    """, facts.toString()));
        } catch (Exception error) {
            return new Edit(null, null, "Je n'ai pas pu lire votre demande (" + error.getMessage() + "). Réessayez.");
        }
        if (!answer.path("understood").asBoolean(true)) {
            String question = answer.path("question").asText("");
            return new Edit(null, null, question.isBlank() ? "Je n'ai pas compris : pouvez-vous préciser ?" : question);
        }

        List<QuoteAgentDtos.DevisLineRequest> lines = new ArrayList<>();
        for (QuoteAgentDtos.DevisLine line : devis.lines()) {
            lines.add(new QuoteAgentDtos.DevisLineRequest(line.id(), line.name(), line.quantity(), line.unitPrice()));
        }
        for (JsonNode change : answer.path("lines")) {
            int index = change.path("line").asInt(0) - 1;
            if (index < 0 || index >= lines.size()) {
                return new Edit(null, null, "La ligne " + (index + 1) + " n'existe pas : le devis en a " + lines.size() + ".");
            }
            QuoteAgentDtos.DevisLine current = devis.lines().get(index);
            QuoteAgentDtos.DevisLineRequest before = lines.get(index);
            String name = text(change, "name", before.name());
            int quantity = change.hasNonNull("quantity") ? Math.max(1, change.path("quantity").asInt(before.quantity())) : before.quantity();
            BigDecimal price = before.unitPrice();
            if (change.path("toConfirm").asBoolean(false)) {
                price = null;
            } else if (change.hasNonNull("pricePerPiece") && current.packQuantity() != null) {
                price = decimal(change.path("pricePerPiece")).multiply(BigDecimal.valueOf(current.packQuantity()));
            } else if (change.hasNonNull("unitPrice")) {
                price = decimal(change.path("unitPrice"));
            } else if (change.hasNonNull("pricePerPiece")) {
                price = decimal(change.path("pricePerPiece"));
            }
            if (price != null && price.signum() < 0) return new Edit(null, null, "Un prix ne peut pas être négatif.");
            lines.set(index, new QuoteAgentDtos.DevisLineRequest(before.id(), name, quantity,
                    price == null ? null : price.setScale(3, RoundingMode.HALF_UP)));
        }
        BigDecimal vat = answer.hasNonNull("vatRate") ? decimal(answer.path("vatRate")) : devis.vatRate();
        int validity = answer.hasNonNull("validityDays") ? answer.path("validityDays").asInt(devis.validityDays()) : devis.validityDays();
        String notes = answer.has("notes") ? blankToNull(answer.path("notes").asText(null)) : devis.notes();
        if (vat.signum() < 0 || vat.compareTo(BigDecimal.valueOf(100)) > 0) return new Edit(null, null, "TVA invalide.");
        if (validity < 1 || validity > 365) return new Edit(null, null, "Validité invalide (1 à 365 jours).");
        String email = blankToNull(answer.path("email").asText(null));
        return new Edit(new QuoteAgentDtos.DevisRequest(lines, vat, validity, notes), email, null);
    }

    /** The e-mail rewritten as the administrator asked; the greeting and the signature stay. */
    public String reviseEmail(String body, String instruction, String model) {
        try {
            JsonNode answer = json.readTree(writer.completeJson(model, """
                    Tu modifies l'e-mail qui accompagne un devis PDF, selon la consigne de l'administrateur.
                    Garde la salutation, la formule de politesse et la signature telles quelles. Français
                    professionnel, vouvoiement. N'ajoute aucun prix, montant, délai, stock ni remise que la
                    consigne ne donne pas. Le devis reste « ci-joint ».
                    Réponds uniquement en JSON : {"body": "<l'e-mail complet>"}
                    """, "E-mail actuel :\n" + body + "\n\nConsigne : « " + instruction + " »"));
            String revised = answer.path("body").asText("");
            return revised.isBlank() ? null : revised.strip();
        } catch (Exception error) {
            return null;
        }
    }

    private static BigDecimal decimal(JsonNode node) {
        return node.isNumber() ? node.decimalValue()
                : new BigDecimal(node.asText("0").replace(" ", "").replace(',', '.'));
    }

    private static String text(JsonNode node, String field, String fallback) {
        String value = node.path(field).asText("");
        return value.isBlank() ? fallback : value.strip();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() || "null".equals(value) ? null : value.strip();
    }
}
