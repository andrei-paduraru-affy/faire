package com.affytechnologies.faire.dataaccess.entity;

import com.affytechnologies.faire.dataaccess.entity.enums.AiJobStatus;
import com.affytechnologies.faire.dataaccess.entity.enums.GitProvider;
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
@Builder(toBuilder = true)
@Entity
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "ai_job", schema = "faire")
public class AiJob {
  @Id
  @GeneratedValue(strategy = GenerationType.AUTO)
  private UUID aiJobId;

  @Version private long version;

  @Column(nullable = false)
  private String repositoryName;

  @Column(nullable = false)
  @Enumerated(EnumType.STRING)
  private GitProvider gitProvider;

  @Column(nullable = false)
  private String repositoryId;

  @Column(nullable = false)
  private String repositoryUrl;

  @Column(nullable = false)
  private String task;

  @Column(nullable = false)
  private String source;

  private String sourceChannelId;

  private String sourceThreadId;

  @Column(nullable = false)
  private String requestedBy;

  @Column(nullable = false)
  @Enumerated(EnumType.STRING)
  private AiJobStatus status;

  @Column(nullable = false)
  private String branchName;

  private String targetBranch;

  private String changeRequestUrl;

  private String errorMessage;

  private String contextSummary;

  private String idempotencyKey;

  private String leaseOwner;

  private LocalDateTime leaseExpiresAt;

  private LocalDateTime heartbeatAt;

  private LocalDateTime executionDeadlineAt;

  private LocalDateTime queuedAt;

  private LocalDateTime startedAt;

  private LocalDateTime completedAt;

  @Column(nullable = false)
  private LocalDateTime createdAt;

  @Column(nullable = false)
  private LocalDateTime updatedAt;
}
