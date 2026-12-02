package tn.com.catering.identity.quoteagent;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface QuoteDocumentRepository extends JpaRepository<QuoteDocument, UUID> {}
