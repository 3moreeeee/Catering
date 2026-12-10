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
    void every1LThenEvery70clThenEvery25cl() {
        List<Item> syrups = List.of(
                item(1, "Sirop Blue Curaçao MONIN 25cl"),
                item(2, "Sirop de caramel MONIN 25cl"),
                item(3, "Sirop de fraise MONIN 70cl"),
                item(4, "Sirop de caramel MONIN 70cl"),
                item(5, "Sirop de chocolat MONIN 1L"),
                item(6, "Le Concentré MONIN Thé Citron 70cl"),
                item(7, "Sirop de Grenadine MONIN 25cl"),
                item(8, "Sirop de Grenadine MONIN 70cl"));
        assertThat(names(syrups)).containsExactly(
                "Sirop de chocolat MONIN 1L",
                "Le Concentré MONIN Thé Citron 70cl",
                "Sirop de caramel MONIN 70cl",
                "Sirop de fraise MONIN 70cl",
                "Sirop de Grenadine MONIN 70cl",
                "Sirop Blue Curaçao MONIN 25cl",
                "Sirop de caramel MONIN 25cl",
                "Sirop de Grenadine MONIN 25cl");
    }

    @Test
    void oneCannedProductShowsItsSizesFromTheBiggest() {
        List<Item> canned = List.of(
                food(1, "canned", "Haricots blancs EMPORIUM 25 g"),
                food(2, "canned", "Maïs doux EMPORIUM 184 g"),
                food(3, "canned", "Haricots blancs EMPORIUM 100 g"),
                food(4, "canned", "Haricots blancs EMPORIUM 50 g"),
                food(5, "canned", "Maïs doux EMPORIUM 850 g"));
        assertThat(names(canned)).containsExactly(
                "Maïs doux EMPORIUM 850 g",
                "Maïs doux EMPORIUM 184 g",
                "Haricots blancs EMPORIUM 100 g",
                "Haricots blancs EMPORIUM 50 g",
                "Haricots blancs EMPORIUM 25 g");
    }

    @Test
    void foodFollowsTheClientsFamilyOrder() {
        List<Item> food = List.of(
                food(1, "red-beans", "Haricots rouges EMPORIUM 184g"),
                food(2, "ketchup", "Ketchup MAYOR 350 ml"),
                food(3, "mustard", "Moutarde de Dijon DIJONA 200g"),
                food(4, "balsamic-vinegar", "Vinaigre balsamique VARVELLO 3L"),
                food(5, "asian-sauces", "Sauce pimentée Sriracha THAI PRIDE 200 ml"),
                food(6, "mustard", "Moutarde de Dijon DIJONA 850g"),
                food(7, "asian-sauces", "Sauce Huître Supreme THAI PRIDE 295 ml"),
                food(8, "red-beans", "Haricots rouges EMPORIUM"));
        assertThat(names(food)).containsExactly(
                "Sauce Huître Supreme THAI PRIDE 295 ml",
                "Sauce pimentée Sriracha THAI PRIDE 200 ml",
                "Vinaigre balsamique VARVELLO 3L",
                "Moutarde de Dijon DIJONA 850g",
                "Moutarde de Dijon DIJONA 200g",
                "Ketchup MAYOR 350 ml",
                "Haricots rouges EMPORIUM 184g",
                "Haricots rouges EMPORIUM");
    }

    @Test
    void moninOpensWithSyrupsAndClosesWithBarTools() {
        List<Item> monin = List.of(
                new Item(new UUID(9, 1), "monin", "bar-tools", "Shaker MONIN", true),
                new Item(new UUID(9, 2), "monin", "fruit-purees", "Purée de cassis MONIN 1L", true),
                new Item(new UUID(9, 3), "monin", null, "Le Concentré de Thé Framboise MONIN 70cl", true),
                new Item(new UUID(9, 4), "monin", "syrups", "Sirop de caramel MONIN 70cl", true));
        // The concentrate has no family: it is shelved with the syrups.
        assertThat(names(monin)).containsExactly(
                "Le Concentré de Thé Framboise MONIN 70cl",
                "Sirop de caramel MONIN 70cl",
                "Purée de cassis MONIN 1L",
                "Shaker MONIN");
    }

    @Test
    void everyGloveSitsTogether() {
        List<Item> hygiene = List.of(
                new Item(new UUID(10, 1), "hygiene", "vinyl-gloves", "Gants en vinyle", true),
                new Item(new UUID(10, 2), "hygiene", "masks", "Masque de protection bleu", true),
                new Item(new UUID(10, 3), "hygiene", "latex-gloves", "Gants en latex (boîte de 100)", true),
                new Item(new UUID(10, 4), "hygiene", "footwear", "Surchaussures en plastique bleu", true),
                new Item(new UUID(10, 5), "hygiene", "nitrile-gloves", "Gants en nitrile bleus", true));
        assertThat(names(hygiene)).containsExactly(
                "Gants en nitrile bleus",
                "Gants en latex (boîte de 100)",
                "Gants en vinyle",
                "Masque de protection bleu",
                "Surchaussures en plastique bleu");
    }

    @Test
    void cupsSitTogetherAndLengthsGoFromTheLongest() {
        List<Item> packaging = List.of(
                new Item(new UUID(11, 1), "packaging", "paper-cups", "Gobelets en carton 125ml SENSO", true),
                new Item(new UUID(11, 2), "packaging", "picks", "Brochette en bois 20 cm", true),
                new Item(new UUID(11, 3), "packaging", "eps-cups", "Gobelet EPS", true),
                new Item(new UUID(11, 4), "packaging", "pet-cups", "Gobelet cylindrique 50 ml", true),
                new Item(new UUID(11, 5), "packaging", "picks", "Brochette en bois 25 cm", true),
                new Item(new UUID(11, 6), "packaging", "cutting-boards", "Planche à découper", true));
        assertThat(names(packaging)).containsExactly(
                "Gobelet cylindrique 50 ml",
                "Gobelets en carton 125ml SENSO",
                "Gobelet EPS",
                "Brochette en bois 25 cm",
                "Brochette en bois 20 cm",
                "Planche à découper");
    }

    @Test
    void photographsStandToScaleBesideTheBiggestOfTheirShelf() {
        Item litre = item(1, "Sirop de chocolat MONIN 1L");
        Item seventy = item(2, "Sirop de caramel MONIN 70cl");
        Item quarter = item(3, "Sirop de caramel MONIN 25cl");
        Item corn = food(4, "sweet-corn", "Maïs doux EMPORIUM 850 g");
        Item beans = food(5, "red-beans", "Haricots rouges EMPORIUM 184g");
        Item peas = food(6, "green-peas", "Petits pois EMPORIUM");
        Item pump = new Item(new UUID(9, 9), "monin", "bar-tools", "Pompe à sirop MONIN pour bouteille de 70cl", true);
        Map<UUID, Double> scales = CatalogueMerchandising.sizeScales(
                List.of(litre, seventy, quarter, corn, beans, peas, pump));
        assertThat(scales.get(litre.id())).isEqualTo(1.0);
        assertThat(scales.get(seventy.id())).isEqualTo(0.888);
        assertThat(scales.get(quarter.id())).isEqualTo(0.63);
        // Every canned good stands on one shelf: the 184 g can beside the 850 g one.
        assertThat(scales.get(corn.id())).isEqualTo(1.0);
        assertThat(scales.get(beans.id())).isEqualTo(0.6);
        // No size in the name, or a size that is not the product's own: no scale.
        assertThat(scales).doesNotContainKeys(peas.id(), pump.id());
    }

    @Test
    void orderableProductsComeBeforeTheOthers() {
        List<UUID> arranged = CatalogueMerchandising.arrange(catalogue, DAY);
        long orderable = catalogue.stream().filter(Item::orderable).count();
        assertThat(arranged.subList(0, (int) orderable)).allMatch(id -> byId.get(id).orderable());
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
        assertThat(CatalogueMerchandising.size("Verrine ronde/carrée 60cc")).isEqualTo(60);
        assertThat(CatalogueMerchandising.size("Brochette en bois 25 cm")).isEqualTo(Double.MAX_VALUE);
        assertThat(CatalogueMerchandising.length("Brochette en bois 25 cm")).isEqualTo(250);
        assertThat(CatalogueMerchandising.length("Papier dentelle rond 114 mm")).isEqualTo(114);
        assertThat(CatalogueMerchandising.length("Film étirable SB 30 cm x 100 m")).isEqualTo(100_000);
        assertThat(CatalogueMerchandising.length("Bol à soupe en kraft 500 ml")).isEqualTo(-1);
    }

    @Test
    void lineIgnoresSizesPacksAndAccents() {
        assertThat(CatalogueMerchandising.line("Verrine cube 150 ml - Le lot de 50 pièces"))
                .isEqualTo(CatalogueMerchandising.line("Verrine cube 100 ml"))
                .isEqualTo("verrine cube");
        assertThat(CatalogueMerchandising.line("Haricots rouges EMPORIUM 184g"))
                .isEqualTo(CatalogueMerchandising.line("Haricots rouges EMPORIUM"));
        assertThat(CatalogueMerchandising.line("Sirop de Caramel Salé MONIN 70cl"))
                .isNotEqualTo(CatalogueMerchandising.line("Sirop de caramel MONIN 70cl"));
    }

    private static Item item(int index, String name) {
        return new Item(new UUID(7, index), "monin", "syrups", name, true);
    }

    private static Item food(int index, String family, String name) {
        return new Item(new UUID(8, index), "food", family, name, true);
    }

    private static List<String> names(List<Item> items) {
        return CatalogueMerchandising.arrange(items, DAY).stream()
                .map(id -> items.stream().filter(item -> item.id().equals(id)).findFirst().orElseThrow().name())
                .toList();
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
                        line + " produit N" + i, i % 17 != 16));
            }
        });
        return items;
    }
}
