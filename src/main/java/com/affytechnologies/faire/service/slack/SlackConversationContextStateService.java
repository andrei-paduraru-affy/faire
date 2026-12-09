package com.affytechnologies.faire.service.slack;

import com.affytechnologies.faire.dataaccess.entity.SlackConversationContextState;
import com.affytechnologies.faire.dataaccess.repository.SlackConversationContextStateRepository;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SlackConversationContextStateService {

  private final SlackConversationContextStateRepository repository;

  @Transactional(readOnly = true)
  public String findLatestContextTimestamp(String channelId, String threadTimestamp) {
    return repository
        .findByConversationKey(conversationKey(channelId, threadTimestamp))
        .map(SlackConversationContextState::getLatestContextTimestamp)
        .orElse(null);
  }

  @Transactional
  public void recordContextTimestamp(
      String channelId, String threadTimestamp, String messageTimestamp) {
    if (isBlank(channelId) || isBlank(messageTimestamp)) {
      return;
    }

    String conversationKey = conversationKey(channelId, threadTimestamp);
    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
    SlackConversationContextState state =
        repository
            .findByConversationKey(conversationKey)
            .orElseGet(
                () ->
                    SlackConversationContextState.builder()
                        .conversationKey(conversationKey)
                        .channelId(channelId)
                        .threadTimestamp(blankToNull(threadTimestamp))
                        .createdAt(now)
                        .build());

    if (isBlank(state.getLatestContextTimestamp())
        || messageTimestamp.compareTo(state.getLatestContextTimestamp()) > 0) {
      state.setLatestContextTimestamp(messageTimestamp);
      state.setUpdatedAt(now);
      repository.save(state);
    }
  }

  String conversationKey(String channelId, String threadTimestamp) {
    return nullToEmpty(channelId) + ":" + nullToEmpty(threadTimestamp);
  }

  private String blankToNull(String value) {
    return isBlank(value) ? null : value;
  }

  private String nullToEmpty(String value) {
    return value == null ? "" : value;
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
