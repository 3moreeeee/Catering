package tn.com.catering.identity.quoteagent.mail;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MailAccountRepository extends JpaRepository<MailAccount, UUID> {

    List<MailAccount> findAllByOrderByCreatedAtAsc();

    Optional<MailAccount> findFirstByActiveTrue();

    boolean existsByEmailIgnoreCase(String email);
}
