package tn.com.catering.identity.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tn.com.catering.identity.repositories.ProductRepository;

/** app.catalog.seed-location replaces the bundled seed (a local run seeds from a file this way). */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:seed-location-test;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "app.jwt.secret=test-only-secret-that-is-longer-than-thirty-two-characters",
        "app.catalog.seed-location=classpath:seed/seed-location-test.json",
        "app.catalog.reconcile-on-startup=false"
})
class CatalogSeederLocationTest {

    @Autowired
    ProductRepository products;

    @Test
    void seedsFromTheConfiguredLocation() {
        assertThat(products.count()).isEqualTo(1);
        assertThat(products.existsBySourceId("seed-location-test-1")).isTrue();
    }
}
