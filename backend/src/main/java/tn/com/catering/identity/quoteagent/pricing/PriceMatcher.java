package tn.com.catering.identity.quoteagent.pricing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tn.com.catering.identity.aiimport.PriceListRow;
import tn.com.catering.identity.aiimport.PriceListRowRepository;
import tn.com.catering.identity.aiimport.PricePicker;
import tn.com.catering.identity.quoteagent.QuoteAgentEnvironment;
import tn.com.catering.identity.quoteagent.QuoteWriterClient;
import tn.com.catering.identity.repositories.BrandRepository;

/**
 * Finds, for a catalogue product, its line in the uploaded price list. Used
 * only to PROPOSE a pairing to the administrator, who confirms it once in
 * "Prix des produits"; a devis then reads the confirmed line and nothing
 * else, so no guess ever reaches a client.
 *
 * <p>The proposal is "sure" when a line names the very article (the same
 * words, the brand aside, the same size); otherwise the model picks among
 * the closest lines, or none.
 */
@Component
public class PriceMatcher {

    private static final Logger log = LoggerFactory.getLogger(PriceMatcher.class);
    static final int CANDIDATES = 8;

    public enum Source { SURE, AI, NONE }

    /**
     * What the printed price is for: one piece (0,190 a cup), the row's whole
     * packet (14,000 for 100 picks; 73,000 for a ream of 500 sheets), or
     * exactly what the catalogue sells (15,200 a box of film).
     */
    public enum PriceBasis { PIECE, PACKET, SOLD_UNIT }

    public record Suggestion(PriceListRow row, Source source) {}

    private final PriceListRowRepository rows;
    private final PricePicker picker;
    private final QuoteWriterClient writer;
    private final QuoteAgentEnvironment env;
    private final ObjectMapper json;
    private final BrandRepository brands;

    public PriceMatcher(PriceListRowRepository rows, PricePicker picker, QuoteWriterClient writer,
                        QuoteAgentEnvironment env, ObjectMapper json, BrandRepository brands) {
        this.rows = rows;
        this.picker = picker;
        this.writer = writer;
        this.env = env;
        this.json = json;
        this.brands = brands;
    }

    /** The rows of the price lists, one per article: the most recent upload's. */
    public List<PriceListRow> currentRows() {
        return latestEdition(rows.findAllByOrderByListNameAscPositionAsc());
    }

    /** The current rows by their key, the identity a confirmed pairing keeps across uploads. */
    public Map<String, PriceListRow> currentRowsByKey() {
        Map<String, PriceListRow> byKey = new LinkedHashMap<>();
        for (PriceListRow row : currentRows()) byKey.put(key(row), row);
        return byKey;
    }

    /**
     * A row's identity: its name and packaging, written loosely. The same
     * line in next year's PDF keeps it, so a confirmed pairing follows the
     * new price; a renamed line loses it and is checked again.
     */
    public static String key(PriceListRow row) {
        return normalise(row.getName()) + "|" + normalise(row.getPackaging());
    }

    public boolean aiConfigured() {
        return env.aiConfigured();
    }

    /** Words a price list may leave out without naming another article: the brands, and a few fillers. */
    public Set<String> neutralWords() {
        Set<String> neutral = new HashSet<>(Set.of("saveur", "gout", "nouveau", "new", "original", "marque"));
        brands.findAll().forEach(brand -> neutral.addAll(PricePicker.words(brand.getName())));
        return neutral;
    }

    public List<PriceListRow> search(List<PriceListRow> all, String query, int limit) {
        return picker.candidates(limit, all, query);
    }

    public Suggestion suggest(String name, String format, String supplierReference, Integer packQuantity,
                              List<PriceListRow> all, Set<String> neutral, String model, boolean useAi) {
        if (all.isEmpty() || name == null || name.isBlank()) return new Suggestion(null, Source.NONE);
        String withFormat = format == null || name.contains(format) ? null : name + " " + format;
        List<PriceListRow> candidates = picker.candidates(CANDIDATES, all, name, supplierReference, withFormat);
        if (candidates.isEmpty()) return new Suggestion(null, Source.NONE);

        String wanted = normalise(name);
        List<PriceListRow> same = candidates.stream().filter(r -> normalise(r.getName()).equals(wanted)).toList();
        if (same.size() == 1) return new Suggestion(same.get(0), Source.SURE);
        String full = withFormat != null ? withFormat : name;
        same = candidates.stream()
                .filter(r -> PricePicker.sameArticle(full, r.getName(), neutral) || PricePicker.sameArticle(name, r.getName(), neutral))
                .toList();
        if (same.size() == 1) return new Suggestion(same.get(0), Source.SURE);

        if (!useAi || !env.aiConfigured()) return new Suggestion(null, Source.NONE);
        int chosen = choose(name, format, packQuantity, candidates, model);
        return chosen < 0 ? new Suggestion(null, Source.NONE) : new Suggestion(candidates.get(chosen), Source.AI);
    }

    /**
     * Pieces in what the catalogue sells: the lot of a product sold by lots,
     * the "LES 100 PIÈCES" its name announces, or one.
     */
    public static int soldPieces(tn.com.catering.identity.entities.Product product) {
        if (product.isPackOnly() && product.getPackQuantity() != null && product.getPackQuantity() > 0) {
            return product.getPackQuantity();
        }
        Integer named = PricePicker.lotIn(product.getNameFr());
        return named == null || named < 1 ? 1 : named;
    }

    /** The site's current price of what the catalogue sells, a guide against a misread basis. */
    public static BigDecimal catalogPrice(tn.com.catering.identity.entities.Product product) {
        if (product.isPackOnly() && product.packPrice() != null) return product.packPrice();
        return product.getPrice() != null ? product.getPrice() : product.getUnitPrice();
    }

    /** The heuristic basis, used when nothing better is known. */
    public static PriceBasis defaultBasis(PriceListRow row) {
        return PricePicker.isPackPrice(row) && row.getCartonQuantity() > 1 ? PriceBasis.PACKET : PriceBasis.PIECE;
    }

    /** Whether a basis can be read from these rows (a packet needs a known packet size). */
    public static boolean applicable(PriceBasis basis, List<PriceListRow> rows) {
        return basis != PriceBasis.PACKET
                || rows.stream().allMatch(r -> r.getCartonQuantity() != null && r.getCartonQuantity() > 1);
    }

    /** The price of what the catalogue sells, from one or more rows (a cup and its lid) read on one basis. */
    public static BigDecimal soldUnitPrice(List<PriceListRow> rows, PriceBasis basis, int soldPieces) {
        BigDecimal total = BigDecimal.ZERO;
        for (PriceListRow row : rows) {
            BigDecimal price = row.getUnitPrice();
            total = total.add(switch (basis) {
                case PIECE -> price.multiply(BigDecimal.valueOf(soldPieces));
                case PACKET -> price.multiply(BigDecimal.valueOf(soldPieces))
                        .divide(BigDecimal.valueOf(row.getCartonQuantity()), 6, RoundingMode.HALF_UP);
                case SOLD_UNIT -> price;
            });
        }
        return total.setScale(3, RoundingMode.HALF_UP);
    }

    /**
     * The basis whose price is nearest the site's current price: the three
     * readings differ by the size of a lot or a packet, so the right one
     * stands out even when the site's price is a little old.
     */
    public static PriceBasis bestBasis(List<PriceListRow> rows, int soldPieces, BigDecimal catalogPrice) {
        if (rows.isEmpty()) return PriceBasis.PIECE;
        if (catalogPrice == null || catalogPrice.signum() <= 0) return defaultBasis(rows.get(0));
        PriceBasis best = defaultBasis(rows.get(0));
        double bestDistance = Double.MAX_VALUE;
        for (PriceBasis basis : PriceBasis.values()) {
            if (!applicable(basis, rows)) continue;
            BigDecimal price = soldUnitPrice(rows, basis, soldPieces);
            if (price.signum() <= 0) continue;
            double distance = Math.abs(Math.log(price.doubleValue() / catalogPrice.doubleValue()));
            if (distance < bestDistance - 1e-9) {
                bestDistance = distance;
                best = basis;
            }
        }
        return best;
    }

    /**
     * The price of one piece from a row: the printed price, or, when the PDF
     * prints the price of a whole packet (a packet of 100 picks at 14,000)
     * and the product is sold by lots, that price divided by the packet.
     */
    public static BigDecimal piecePrice(PriceListRow row, boolean soldByLots) {
        BigDecimal price = row.getUnitPrice();
        if (soldByLots && PricePicker.isPackPrice(row) && row.getCartonQuantity() > 1) {
            price = price.divide(BigDecimal.valueOf(row.getCartonQuantity()), 6, RoundingMode.HALF_UP);
        }
        return price;
    }

    /** Where the price is in the PDF, as printed, so the administrator can check it in one glance. */
    public static String describe(PriceListRow row) {
        String text = "PDF « " + row.getListName() + " », page " + row.getPage() + " : " + row.getName()
                + " — " + row.getPriceText() + " TND HT"
                + (row.getPackaging() == null || row.getPackaging().isBlank() ? "" : " (" + row.getPackaging() + ")");
        return text.length() > 280 ? text.substring(0, 279) + "…" : text;
    }

    /** One row per article: the one from the most recent upload. */
    public static List<PriceListRow> latestEdition(List<PriceListRow> all) {
        Map<String, PriceListRow> newest = new LinkedHashMap<>();
        for (PriceListRow row : all) {
            newest.merge(key(row), row, (kept, other) -> other.getUploadedAt().isAfter(kept.getUploadedAt()) ? other : kept);
        }
        List<PriceListRow> list = new ArrayList<>(newest.values());
        list.sort(Comparator.comparing(PriceListRow::getListName).thenComparingInt(PriceListRow::getPosition));
        return list;
    }

    public static String normalise(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ")
                .strip();
    }

    private int choose(String name, String format, Integer packQuantity, List<PriceListRow> candidates, String model) {
        StringBuilder user = new StringBuilder();
        user.append("Article du catalogue : ").append(name);
        if (format != null) user.append(" — format ").append(format);
        if (packQuantity != null) user.append(" — vendu par lot de ").append(packQuantity);
        user.append("\n\nLignes de la liste de prix :\n");
        for (int i = 0; i < candidates.size(); i++) {
            PriceListRow row = candidates.get(i);
            user.append(i).append(". ").append(row.getName())
                    .append(" | ").append(row.getPriceText()).append(" TND HT")
                    .append(row.getCartonQuantity() == null ? "" : " | colisage " + row.getCartonQuantity())
                    .append(row.getSection() == null ? "" : " | rubrique " + row.getSection())
                    .append(row.getPackaging() == null ? "" : " | conditionnement : " + row.getPackaging())
                    .append('\n');
        }
        String system = """
                Tu rapproches un article du catalogue des lignes de la liste de prix de l'entreprise, qui est
                le distributeur de ces marques.
                Choisis la ligne qui désigne le même article : même produit, même parfum, couleur ou
                variante, même contenance ou dimension.
                - La liste n'écrit souvent pas la marque (MONIN, Dijona, Mayor…) : une ligne sans marque
                  peut être le même article. Ce n'est pas une raison pour la refuser.
                - Les noms peuvent être en français ou en anglais (« Soy Sauce » = « Sauce soja »).
                - Une contenance différente (70 cl contre 1 L, 25 cl contre 70 cl) est un autre article.
                - Un parfum ou une variante différente (fraise / fraise des bois, sans sucre, bio) est un
                  autre article. Un couvercle seul n'est pas le pot avec son couvercle.
                - Les différences d'écriture ne comptent pas : majuscules, accents, « de », pluriel,
                  « 25cl » / « 25 cl », « gr » / « g », ordre des mots, « pique » / « pics »,
                  « rond » / « diam. », « 26cm x 36,5cm » / « 26 x 36,5 CM », une référence en tête de
                  ligne (« P/PCG-11-B Verre… »), « LES 100 PIÈCES » (c'est le lot vendu, pas le produit).
                - Le nom du catalogue peut ajouter un mot descriptif absent de la liste (« rectangulaire »,
                  « en papier », « simple ») : la ligne reste le même article si le reste concorde.
                Ta réponse est une proposition qu'un administrateur vérifiera. Si aucune ligne ne désigne
                vraiment ce produit, réponds -1.
                Réponds uniquement en JSON : {"index": <numéro de la ligne, ou -1>, "raison": "<courte>"}.
                """;
        for (int attempt = 1; ; attempt++) {
            try {
                JsonNode node = json.readTree(writer.completeJson(model, system, user.toString()));
                int index = node.path("index").asInt(-1);
                return index >= 0 && index < candidates.size() ? index : -1;
            } catch (QuoteWriterClient.WriterException busy) {
                // The free tier allows a few requests a minute: wait, then try again.
                if (env.async() && attempt < 4 && busy.getMessage() != null && busy.getMessage().contains("429")) {
                    try {
                        Thread.sleep(5000L * attempt);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return -1;
                    }
                    continue;
                }
                log.warn("Price-list match failed for '{}': {}", name, busy.getMessage());
                return -1;
            } catch (Exception error) {
                log.warn("Price-list match failed for '{}': {}", name, error.getMessage());
                return -1;
            }
        }
    }
}
