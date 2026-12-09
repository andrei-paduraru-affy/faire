package com.affytechnologies.faire.dataaccess.repository;

import com.affytechnologies.faire.dataaccess.entity.SlackConversationContextState;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SlackConversationContextStateRepository
    extends JpaRepository<SlackConversationContextState, UUID> {

  Optional<SlackConversationContextState> findByConversationKey(String conversationKey);
}
