package tn.com.catering.identity.services;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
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
 *   <li>Within a division, each family stays together; within a family, products
 *       of one kind sit together (every sauce, then every mustard), and within a
 *       kind the sizes rise (every 70 cl syrup, then every 1 L); one product
 *       line keeps its sizes together.
 *   <li>Promoted products lead their family.
 * </ul>
 *
 * The order is the same every day and for every page, so pagination neither
 * repeats nor skips a product. Pure and database-independent: it only sees the
 * handful of fields below.
 */
final class CatalogueMerchandising {

    record Item(UUID id, String division, String family, String name, boolean promoted, boolean orderable) {}

    /** The storefront's division order, as the division bar and the menu show it. */
    private static final List<String> DIVISIONS = List.of("food", "packaging", "monin", "hygiene");

    /** "70cl", "1 L", "1,36 kg", "500 ml": the size written in a product's name. */
    private static final Pattern SIZE = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(kg|g|cl|ml|l)\\b");

    private CatalogueMerchandising() {}

    /** The day is no longer used: the tidy order does not change from one day to the next. */
    static List<UUID> arrange(List<Item> items, LocalDate day) {
        return items.stream().sorted(ORDER).map(Item::id).toList();
    }

    private static final Comparator<Item> ORDER = Comparator
            .comparing((Item item) -> !item.orderable())
            .thenComparingInt(item -> divisionRank(item.division()))
            .thenComparing(item -> String.valueOf(item.family()))
            .thenComparing(item -> !item.promoted())
            .thenComparing(item -> kind(item.name()))
            .thenComparingDouble(item -> size(item.name()))
            .thenComparing(item -> stem(item.name()))
            .thenComparing(item -> plain(item.name()))
            .thenComparing(Item::id);

    private static int divisionRank(String division) {
        int rank = DIVISIONS.indexOf(division);
        return rank < 0 ? DIVISIONS.size() : rank;
    }

    /**
     * The size in a product's name, in millilitres or grams, so that equal sizes
     * sort together and smaller ones first. A name without a size goes last.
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

    /** The first word of a name, which says what the product is: "sauce", "sirop", "moutarde". */
    static String kind(String name) {
        return Arrays.stream(plain(name).split("[^a-z]+"))
                .filter(word -> word.length() > 2)
                .findFirst()
                .orElse("");
    }

    /**
     * The words that identify a product line, so "Caissettes N°5" and "N°6" are
     * recognised as the same product in another size.
     */
    static String stem(String name) {
        return Arrays.stream(plain(name).split("[^a-z0-9]+"))
                .filter(word -> word.length() > 2 && word.chars().allMatch(Character::isLetter))
                .limit(2)
                .collect(Collectors.joining(" "));
    }

    private static String plain(String name) {
        return Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT);
    }
}
