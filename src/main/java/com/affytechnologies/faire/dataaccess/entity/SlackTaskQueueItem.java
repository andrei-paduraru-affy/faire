package com.affytechnologies.faire.dataaccess.entity;

import com.affytechnologies.faire.dataaccess.entity.enums.SlackTaskQueueStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@Builder
@Entity
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "slack_task_queue", schema = "faire")
public class SlackTaskQueueItem {

  @Id
  @GeneratedValue(strategy = GenerationType.AUTO)
  private UUID slackTaskQueueId;

  @Version private long version;

  @Column(nullable = false, unique = true)
  private String eventKey;

  @Column(nullable = false)
  private String channelId;

  private String sourceThreadId;

  private String replyThreadTimestamp;

  private String messageTimestamp;

  private String contextThreadTimestamp;

  private String oldestContextTimestamp;

  @Column(nullable = false)
  private String requestedBy;

  private String username;

  @Column(nullable = false)
  private String rawText;

  private String repositoryHint;

  @Column(nullable = false)
  private String task;

  @Column(nullable = false)
  @Enumerated(EnumType.STRING)
  private SlackTaskQueueStatus status;

  @Column(nullable = false)
  private int attemptCount;

  @Column(nullable = false)
  private LocalDateTime availableAt;

  private String leaseOwner;

  private LocalDateTime leaseExpiresAt;

  private LocalDateTime heartbeatAt;

  private LocalDateTime acknowledgedAt;

  private LocalDateTime resultNotifiedAt;

  private String lastErrorMessage;

  private LocalDateTime completedAt;

  @Column(nullable = false)
  private LocalDateTime createdAt;

  @Column(nullable = false)
  private LocalDateTime updatedAt;
}
