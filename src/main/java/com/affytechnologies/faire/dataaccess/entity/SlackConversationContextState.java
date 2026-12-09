package com.affytechnologies.faire.dataaccess.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@Builder(toBuilder = true)
@Entity
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "slack_conversation_context_state", schema = "faire")
public class SlackConversationContextState {

  @Id
  @GeneratedValue(strategy = GenerationType.AUTO)
  private UUID slackConversationContextStateId;

  @Column(nullable = false)
  private String conversationKey;

  @Column(nullable = false)
  private String channelId;

  private String threadTimestamp;

  @Column(nullable = false)
  private String latestContextTimestamp;

  @Column(nullable = false)
  private LocalDateTime createdAt;

  @Column(nullable = false)
  private LocalDateTime updatedAt;
}
