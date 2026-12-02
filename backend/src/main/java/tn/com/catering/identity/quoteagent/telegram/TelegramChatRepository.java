package tn.com.catering.identity.quoteagent.telegram;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TelegramChatRepository extends JpaRepository<TelegramChat, Long> {

    List<TelegramChat> findAllByOrderByLinkedAtAsc();
}
