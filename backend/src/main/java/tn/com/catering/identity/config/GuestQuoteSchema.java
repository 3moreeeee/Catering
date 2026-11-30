package tn.com.catering.identity.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Lets a quote exist without an account.
 *
 * <p>A demande de devis sent from the storefront without signing in has no
 * buyer account behind it, so {@code quotes.person_id} becomes optional.
 * Hibernate's {@code ddl-auto: update} adds columns but never relaxes an
 * existing NOT NULL, so this does it once. Dropping a constraint that is
 * already gone changes nothing, which makes every later start a no-op.
 */
@Component
@Order(0)
public class GuestQuoteSchema implements ApplicationRunner {

    private static final Logger LOGGER = LoggerFactory.getLogger(GuestQuoteSchema.class);

    private final JdbcTemplate jdbc;

    public GuestQuoteSchema(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            jdbc.execute("ALTER TABLE quotes ALTER COLUMN person_id DROP NOT NULL");
        } catch (RuntimeException e) {
            // A read-only or unusual database must not stop the storefront; a
            // guest quote would then fail on insert and say so in the logs.
            LOGGER.warn("Could not make quotes.person_id optional: {}", e.getMessage());
        }
    }
}
