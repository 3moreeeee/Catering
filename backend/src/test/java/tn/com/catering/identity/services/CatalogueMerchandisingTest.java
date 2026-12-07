package tn.com.catering.identity.services;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tn.com.catering.identity.services.CatalogueMerchandising.Item;

class CatalogueMerchandisingTest {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 8);

    /** Same proportions as the real catalogue, with several sizes of each product line. */
    private final List<Item> catalogue = catalogue();
    private final Map<UUID, Item> byId = catalogue.stream().collect(Collectors.toMap(Item::id, item -> item));

    @Test
    void everyProductAppearsExactlyOnce() {
        assertThat(CatalogueMerchandising.arrange(catalogue, DAY))
                .hasSameSizeAs(catalogue)
                .doesNotHaveDuplicates()
                .containsExactlyInAnyOrderElementsOf(catalogue.stream().map(Item::id).toList());
    }

    @Test
    void divisionsFollowTheStorefrontOrder() {
        List<String> divisions = arrangedItems().stream()
                .filter(Item::orderable)
                .map(Item::division)
                .distinct()
                .toList();
        assertThat(divisions).containsExactly("food", "packaging", "monin", "hygiene");
    }

    @Test
    void eachFamilyStaysTogether() {
        List<Item> orderable = arrangedItems().stream().filter(Item::orderable).toList();
        List<String> runs = new ArrayList<>();
        for (Item item : orderable) {
            String key = item.division() + "/" + item.family();
            if (runs.isEmpty() || !runs.getLast().equals(key)) runs.add(key);
        }
        assertThat(runs).doesNotHaveDuplicates();
    }

    @Test
    void oneSizeSitsTogetherWithinAFamily() {
        List<Item> syrups = List.of(
                item(1, "Sirop de vanille MONIN 1L"),
                item(2, "Sirop de fraise MONIN 70cl"),
                item(3, "Sirop de caramel MONIN 1L"),
                item(4, "Sirop de menthe MONIN 70cl"),
                item(5, "Sirop de coco MONIN 25cl"));
        List<String> arranged = CatalogueMerchandising.arrange(syrups, DAY).stream()
                .map(id -> syrups.stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow().name())
                .toList();
        assertThat(arranged).containsExactly(
                "Sirop de coco MONIN 25cl",
                "Sirop de fraise MONIN 70cl",
                "Sirop de menthe MONIN 70cl",
                "Sirop de caramel MONIN 1L",
                "Sirop de vanille MONIN 1L");
    }

    @Test
    void oneKindSitsTogetherWithSizesRising() {
        List<Item> condiments = List.of(
                item(1, "Moutarde de Dijon DIJONA 850g"),
                item(2, "Sauce barbecue MAYOR 350ml"),
                item(3, "Moutarde de Dijon DIJONA 200g"),
                item(4, "Sauce soja THAI PRIDE 295 ml"),
                item(5, "Ketchup MAYOR 350 ml"));
        List<String> arranged = CatalogueMerchandising.arrange(condiments, DAY).stream()
                .map(id -> condiments.stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow().name())
                .toList();
        assertThat(arranged).containsExactly(
                "Ketchup MAYOR 350 ml",
                "Moutarde de Dijon DIJONA 200g",
                "Moutarde de Dijon DIJONA 850g",
                "Sauce soja THAI PRIDE 295 ml",
                "Sauce barbecue MAYOR 350ml");
    }

    @Test
    void orderableProductsComeBeforeTheOthers() {
        List<UUID> arranged = CatalogueMerchandising.arrange(catalogue, DAY);
        long orderable = catalogue.stream().filter(Item::orderable).count();
        assertThat(arranged.subList(0, (int) orderable)).allMatch(id -> byId.get(id).orderable());
    }

    @Test
    void promotedProductsLeadTheirFamily() {
        List<Item> orderable = arrangedItems().stream().filter(Item::orderable).toList();
        for (int i = 1; i < orderable.size(); i++) {
            Item before = orderable.get(i - 1);
            Item item = orderable.get(i);
            boolean sameFamily = before.division().equals(item.division()) && before.family().equals(item.family());
            if (sameFamily && item.promoted()) {
                assertThat(before.promoted()).as("%s is promoted but follows %s", item.name(), before.name()).isTrue();
            }
        }
    }

    @Test
    void theOrderIsStableWhateverTheInputOrderOrTheDay() {
        assertThat(CatalogueMerchandising.arrange(catalogue, DAY))
                .isEqualTo(CatalogueMerchandising.arrange(new ArrayList<>(catalogue).reversed(), DAY))
                .isEqualTo(CatalogueMerchandising.arrange(catalogue, DAY.plusDays(1)));
    }

    @Test
    void sizeReadsLitresCentilitresAndGrams() {
        assertThat(CatalogueMerchandising.size("Sirop MONIN 70cl")).isEqualTo(700);
        assertThat(CatalogueMerchandising.size("Sirop MONIN 1L")).isEqualTo(1000);
        assertThat(CatalogueMerchandising.size("Purée MONIN 1,36 kg")).isEqualTo(1360);
        assertThat(CatalogueMerchandising.size("Moutarde DIJONA 200g")).isEqualTo(200);
        assertThat(CatalogueMerchandising.size("Shaker MONIN")).isEqualTo(Double.MAX_VALUE);
    }

    @Test
    void stemIgnoresSizesAndAccents() {
        assertThat(CatalogueMerchandising.stem("Caissettes à Pâtisserie blanche N°5- LES 250 PIÈCES"))
                .isEqualTo(CatalogueMerchandising.stem("Caissettes à Pâtisserie blanche N°7- LES 250 PIÈCES"))
                .isEqualTo("caissettes patisserie");
    }

    private static Item item(int index, String name) {
        return new Item(new UUID(7, index), "monin", "syrups", name, false, true);
    }

    private List<Item> arrangedItems() {
        return CatalogueMerchandising.arrange(catalogue, DAY).stream().map(byId::get).toList();
    }

    private static List<Item> catalogue() {
        Map<String, Integer> sizes = new HashMap<>(Map.of("food", 25, "monin", 91, "packaging", 156, "hygiene", 21));
        List<Item> items = new ArrayList<>();
        sizes.forEach((division, size) -> {
            for (int i = 0; i < size; i++) {
                String line = division + "alpha" + (char) ('a' + i / 3 % 26) + (char) ('a' + i / 78);
                items.add(new Item(new UUID(division.hashCode(), i), division, "family" + i % 5,
                        line + " produit N" + i, i == 1, i % 17 != 16));
            }
        });
        return items;
    }
}
