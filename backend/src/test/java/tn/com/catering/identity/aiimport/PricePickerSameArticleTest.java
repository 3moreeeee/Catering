package tn.com.catering.identity.aiimport;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

/** The certain matches the quote agent takes without asking the model, on names from the 2026 price list. */
class PricePickerSameArticleTest {

    private static final Set<String> BRANDS = Set.of("monin", "mayor", "dijona", "varvello");

    @Test
    void theBrandTheListLeavesOutDoesNotHideTheArticle() {
        assertThat(PricePicker.sameArticle("Sirop de Fraise Monin 25cl", "Sirop de Fraise  25cl", BRANDS)).isTrue();
        assertThat(PricePicker.sameArticle("Sirop saveur bubble gum 70 cl MONIN", "Sirop Bubble Gum 70cl", Set.of("monin", "saveur"))).isTrue();
        assertThat(PricePicker.sameArticle("Purée de pêche MONIN 1L", "Purée de Peche 1L", BRANDS)).isTrue();
        assertThat(PricePicker.sameArticle("Sirop caramel salé MONIN 70cl", "Sirop caramel salée 70cl", BRANDS)).isTrue();
        assertThat(PricePicker.sameArticle("Sur chaussure PVC L & XL", "Sur chaussure PVC L &  X L", BRANDS)).isTrue();
    }

    @Test
    void anotherSizeFlavourOrPartIsAnotherArticle() {
        assertThat(PricePicker.sameArticle("Sirop de Fraise Monin 25cl", "Sirop de Fraise 1L", BRANDS)).isFalse();
        assertThat(PricePicker.sameArticle("Sirop thé framboise MONIN 70cl", "Sirop de Framboise 70cl", BRANDS)).isFalse();
        assertThat(PricePicker.sameArticle("Sirop sans sucre fraise MONIN 25cl", "Sirop de Fraise 25cl", BRANDS)).isFalse();
        assertThat(PricePicker.sameArticle("Verrine cube 150ml avec couvercle", "COUVERCLE VERRINE CUBE 150 ML", BRANDS)).isFalse();
        assertThat(PricePicker.sameArticle("Sirop de Fraise Monin 25cl", "Coffret sirops 25cl : Mojito-Fraise-Bleu Curaçao", BRANDS)).isFalse();
    }
}
