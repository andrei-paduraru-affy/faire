package com.affytechnologies.faire.service.slack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.affytechnologies.faire.dataaccess.entity.SlackConversationContextState;
import com.affytechnologies.faire.dataaccess.repository.SlackConversationContextStateRepository;
import java.util.Optional;

import com.affytechnologies.faire.service.slack.SlackConversationContextStateService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SlackConversationContextStateServiceTest {

  @Mock private SlackConversationContextStateRepository repository;

  @InjectMocks private SlackConversationContextStateService service;

  @Test
  void findsLatestTimestampByConversationKey() {
    when(repository.findByConversationKey("C123:"))
        .thenReturn(Optional.of(state("C123:", "1770000000.000100")));

    assertThat(service.findLatestContextTimestamp("C123", null))
        .isEqualTo("1770000000.000100");
  }

  @Test
  void recordsNewConversationTimestamp() {
    when(repository.findByConversationKey("C123:")).thenReturn(Optional.empty());

    service.recordContextTimestamp("C123", null, "1770000000.000100");

    ArgumentCaptor<SlackConversationContextState> stateCaptor =
        ArgumentCaptor.forClass(SlackConversationContextState.class);
    verify(repository).save(stateCaptor.capture());
    SlackConversationContextState state = stateCaptor.getValue();
    assertThat(state.getConversationKey()).isEqualTo("C123:");
    assertThat(state.getChannelId()).isEqualTo("C123");
    assertThat(state.getThreadTimestamp()).isNull();
    assertThat(state.getLatestContextTimestamp()).isEqualTo("1770000000.000100");
    assertThat(state.getCreatedAt()).isNotNull();
    assertThat(state.getUpdatedAt()).isNotNull();
  }

  @Test
  void recordsThreadConversationTimestamp() {
    when(repository.findByConversationKey("C123:1770000000.000000")).thenReturn(Optional.empty());

    service.recordContextTimestamp("C123", "1770000000.000000", "1770000000.000100");

    ArgumentCaptor<SlackConversationContextState> stateCaptor =
        ArgumentCaptor.forClass(SlackConversationContextState.class);
    verify(repository).save(stateCaptor.capture());
    SlackConversationContextState state = stateCaptor.getValue();
    assertThat(state.getConversationKey()).isEqualTo("C123:1770000000.000000");
    assertThat(state.getThreadTimestamp()).isEqualTo("1770000000.000000");
    assertThat(state.getLatestContextTimestamp()).isEqualTo("1770000000.000100");
  }

  @Test
  void updatesExistingConversationOnlyWhenTimestampAdvances() {
    SlackConversationContextState state = state("C123:", "1770000000.000100");
    when(repository.findByConversationKey("C123:")).thenReturn(Optional.of(state));

    service.recordContextTimestamp("C123", null, "1770000000.000200");

    assertThat(state.getLatestContextTimestamp()).isEqualTo("1770000000.000200");
    verify(repository).save(state);
  }

  @Test
  void doesNotMoveConversationTimestampBackwards() {
    SlackConversationContextState state = state("C123:", "1770000000.000200");
    when(repository.findByConversationKey("C123:")).thenReturn(Optional.of(state));

    service.recordContextTimestamp("C123", null, "1770000000.000100");

    assertThat(state.getLatestContextTimestamp()).isEqualTo("1770000000.000200");
    verify(repository, never()).save(state);
  }

  private SlackConversationContextState state(String conversationKey, String latestTimestamp) {
    return SlackConversationContextState.builder()
        .conversationKey(conversationKey)
        .channelId("C123")
        .latestContextTimestamp(latestTimestamp)
        .build();
  }
}
