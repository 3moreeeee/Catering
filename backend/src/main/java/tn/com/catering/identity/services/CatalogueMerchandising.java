package tn.com.catering.identity.services;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The order of the catalogue while browsing: tidy, like the shelves of a shop.
 *
 * <ul>
 *   <li>Products that can be ordered now (photograph, stock) come first.
 *   <li>Divisions follow the storefront's own order: agro-alimentaire, emballage,
 *       MONIN, hygiène.
 *   <li>Families follow the shop's order where the client set one (agro-alimentaire:
 *       Asian sauces, Varvello, mustards, sauces, then the canned goods; MONIN:
 *       syrups first, bar tools last), otherwise their name.
 *   <li>Within a family, one product's sizes sit side by side, the biggest first
 *       (beans 850 g, then 184 g). Products come biggest first too: every 1 L
 *       syrup, then every 70 cl one (each followed by its own 25 cl), then the
 *       ones sold only in 25 cl. Within a size, one kind sits together.
 * </ul>
 *
 * The order is the same every day and for every page, so pagination neither
 * repeats nor skips a product. Pure and database-independent: it only sees the
 * handful of fields below.
 */
final class CatalogueMerchandising {

    record Item(UUID id, String division, String family, String name, boolean orderable) {}

    /** The storefront's division order, as the division bar and the menu show it. */
    private static final List<String> DIVISIONS = List.of("food", "packaging", "monin", "hygiene");

    /** The client's family order, per division; a family not listed comes after, by name. */
    private static final Map<String, List<String>> FAMILIES = Map.of(
            "food", List.of(
                    "asian-sauces",
                    "balsamic-vinegar", "balsamic-cream",
                    "mustard",
                    "ketchup", "mayonnaise", "barbecue",
                    "sweet-corn", "red-beans", "white-beans", "green-peas", "sliced-mushrooms"),
            "monin", List.of("syrups", "fruit-purees", "sauces", "frappe-bases"));

    /** Families that close their division, after the unlisted ones. */
    private static final Map<String, List<String>> LAST_FAMILIES = Map.of("monin", List.of("bar-tools"));

    /** "70cl", "1 L", "1,36 kg", "500 ml": the size written in a product's name. */
    private static final Pattern SIZE = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(kg|g|cl|ml|l)\\b");

    /** What a name says besides the product: a pack ("- Les 250 pièces", "(lot de 100)") or a count. */
    private static final Pattern PACK = Pattern.compile("\\s-\\s.*$|\\(.*?\\)|\\b(?:les?|lot|pieces?)\\b|\\d+");

    /** A name without a size. */
    private static final double NO_SIZE = -1;

    private CatalogueMerchandising() {}

    /** The day is no longer used: the tidy order does not change from one day to the next. */
    static List<UUID> arrange(List<Item> items, LocalDate day) {
        // A product line ranks by its biggest size, so its smaller sizes follow it.
        Map<String, Double> lineSize = new HashMap<>();
        for (Item item : items) {
            lineSize.merge(lineKey(item), sizeOrNone(item.name()), Math::max);
        }
        Comparator<Item> order = Comparator
                .comparing((Item item) -> !item.orderable())
                .thenComparingInt(item -> divisionRank(item.division()))
                .thenComparingInt(item -> familyRank(item.division(), item.family()))
                .thenComparing(item -> String.valueOf(item.family()))
                .thenComparing(item -> -lineSize.get(lineKey(item)))
                .thenComparing(item -> kind(item.name()))
                .thenComparing(item -> line(item.name()))
                .thenComparing(item -> -sizeOrNone(item.name()))
                .thenComparing(item -> plain(item.name()))
                .thenComparing(Item::id);
        return items.stream().sorted(order).map(Item::id).toList();
    }

    private static int divisionRank(String division) {
        int rank = DIVISIONS.indexOf(division);
        return rank < 0 ? DIVISIONS.size() : rank;
    }

    private static int familyRank(String division, String family) {
        List<String> first = FAMILIES.getOrDefault(division, List.of());
        // List.of() refuses indexOf(null), and a product may have no family.
        if (family == null) return first.size();
        int rank = first.indexOf(family);
        if (rank >= 0) return rank;
        int last = LAST_FAMILIES.getOrDefault(division, List.of()).indexOf(family);
        return last >= 0 ? first.size() + 1 + last : first.size();
    }

    private static String lineKey(Item item) {
        return item.division() + "/" + item.family() + "/" + line(item.name());
    }

    /**
     * The size in a product's name, in millilitres or grams, so that equal sizes
     * sort together. A name without a size gives {@link Double#MAX_VALUE}.
     */
    static double size(String name) {
        Matcher matcher = SIZE.matcher(plain(name));
        if (!matcher.find()) return Double.MAX_VALUE;
        double value = Double.parseDouble(matcher.group(1).replace(',', '.'));
        return switch (matcher.group(2)) {
            case "kg", "l" -> value * 1000;
            case "cl" -> value * 10;
            default -> value;
        };
    }

    /** The size for a biggest-first order: a name without a size comes after every size. */
    private static double sizeOrNone(String name) {
        double size = size(name);
        return size == Double.MAX_VALUE ? NO_SIZE : size;
    }

    /** The first word of a name, which says what the product is: "sauce", "sirop", "moutarde". */
    static String kind(String name) {
        return Arrays.stream(plain(name).split("[^a-z]+"))
                .filter(word -> word.length() > 2)
                .findFirst()
                .orElse("");
    }

    /**
     * A product line: its name without size, pack or short words, so "Haricots
     * rouges EMPORIUM 184g" and "Haricots rouges EMPORIUM" are one product in two sizes.
     */
    static String line(String name) {
        String withoutSize = SIZE.matcher(plain(name)).replaceAll(" ");
        return Arrays.stream(PACK.matcher(withoutSize).replaceAll(" ").split("[^a-z]+"))
                // "de", "la", "en": so "Sirop de caramel" sorts under c, beside "Sirop Cookie".
                .filter(word -> word.length() > 2)
                .collect(Collectors.joining(" "));
    }

    private static String plain(String name) {
        return Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT);
    }
}
