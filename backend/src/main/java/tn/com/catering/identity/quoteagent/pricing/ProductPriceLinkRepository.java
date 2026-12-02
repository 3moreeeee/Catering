package tn.com.catering.identity.quoteagent.pricing;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductPriceLinkRepository extends JpaRepository<ProductPriceLink, UUID> {

    List<ProductPriceLink> findByState(PriceLinkState state);
}
