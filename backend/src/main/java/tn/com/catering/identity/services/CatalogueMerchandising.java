package tn.com.catering.identity.services;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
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
 *   <li>Families follow the client's order, so families of one sort sit together
 *       (agro-alimentaire: Asian sauces, Varvello, mustards, sauces, then canned
 *       goods; every cup together, every glove together; MONIN: syrups first,
 *       bar tools last). A family not listed comes after, by name.
 *   <li>Within a family the biggest size comes first: every 1 L syrup, then every
 *       70 cl one, then every 25 cl one; beans 850 g before 184 g. Within a size,
 *       one kind sits together, then one product line; a line's lengths go from
 *       the longest (skewers 25 cm, then 20 cm).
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
            "packaging", List.of(
                    // Bowls, trays and boxes
                    "food-containers", "food-packaging", "kraft-packaging", "microwave-trays",
                    "cardboard-packaging", "sauce-pots",
                    // Cups and glasses
                    "pet-cups", "paper-cups", "eps-cups", "glassware",
                    "paper-straws", "plastic-straws",
                    "plastic-cutlery", "wooden-cutlery",
                    "verrines",
                    "picks", "verrines-picks",
                    // Pastry
                    "baking-cups", "doilies", "pastry-ribbon", "piping-bags",
                    // Films and papers
                    "cling-film", "aluminium-foil", "baking-paper",
                    // Kitchen equipment
                    "polycarbonate-containers", "cutting-boards", "serving-trays"),
            "monin", List.of("syrups", "fruit-purees", "sauces", "frappe-bases"),
            "hygiene", List.of(
                    "nitrile-gloves", "latex-gloves", "vinyl-gloves",
                    "chef-hats", "headwear",
                    "masks",
                    "aprons-coats", "sleeves",
                    "footwear"));

    /** Families that close their division, after the unlisted ones. */
    private static final Map<String, List<String>> LAST_FAMILIES = Map.of("monin", List.of("bar-tools"));

    /**
     * Where a product without a family is shelved: a MONIN concentrate with the
     * syrups, ice-cream cones with the pastry cups.
     */
    private static final Map<String, String> NO_FAMILY = Map.of("monin", "syrups", "packaging", "baking-cups");

    /** "70cl", "1 L", "1,36 kg", "500 ml", "400cc": the volume or weight written in a name. */
    private static final Pattern SIZE = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(kg|g|cl|ml|l|cc)\\b");

    /** "25 cm", "114 mm", "100m": a length written in a name. */
    private static final Pattern LENGTH = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(cm|mm|m)\\b");

    /** What a name says besides the product: a pack ("- Les 250 pièces", "(lot de 100)") or a count. */
    private static final Pattern PACK = Pattern.compile("\\s-\\s.*$|\\(.*?\\)|\\b(?:les?|lot|pieces?)\\b|\\d+");

    /** A name without a size or a length: after every size. */
    private static final double NONE = -1;

    private static final Comparator<Item> ORDER = Comparator
            .comparing((Item item) -> !item.orderable())
            .thenComparingInt(item -> divisionRank(item.division()))
            .thenComparingInt(item -> familyRank(item.division(), shelf(item)))
            .thenComparing(item -> String.valueOf(shelf(item)))
            .thenComparing(item -> -sizeOrNone(item.name()))
            .thenComparing(item -> kind(item.name()))
            .thenComparing(item -> line(item.name()))
            .thenComparing(item -> -length(item.name()))
            .thenComparing(item -> plain(item.name()))
            .thenComparing(Item::id);

    private CatalogueMerchandising() {}

    /** The day is no longer used: the tidy order does not change from one day to the next. */
    static List<UUID> arrange(List<Item> items, LocalDate day) {
        return items.stream().sorted(ORDER).map(Item::id).toList();
    }

    private static int divisionRank(String division) {
        int rank = DIVISIONS.indexOf(division);
        return rank < 0 ? DIVISIONS.size() : rank;
    }

    private static String shelf(Item item) {
        return item.family() != null ? item.family() : NO_FAMILY.get(item.division());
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

    /**
     * The volume or weight in a product's name, in millilitres or grams, so that
     * equal sizes sort together. A name without one gives {@link Double#MAX_VALUE}.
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

    private static double sizeOrNone(String name) {
        double size = size(name);
        return size == Double.MAX_VALUE ? NONE : size;
    }

    /** The last length in a product's name, in millimetres; {@link #NONE} without one. */
    static double length(String name) {
        Matcher matcher = LENGTH.matcher(plain(name));
        double length = NONE;
        while (matcher.find()) {
            double value = Double.parseDouble(matcher.group(1).replace(',', '.'));
            length = switch (matcher.group(2)) {
                case "m" -> value * 1000;
                case "cm" -> value * 10;
                default -> value;
            };
        }
        return length;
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
        String withoutSize = LENGTH.matcher(SIZE.matcher(plain(name)).replaceAll(" ")).replaceAll(" ");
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
