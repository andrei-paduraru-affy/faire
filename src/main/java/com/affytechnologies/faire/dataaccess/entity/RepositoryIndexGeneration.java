package com.affytechnologies.faire.dataaccess.entity;

import com.affytechnologies.faire.dataaccess.entity.enums.GitProvider;
import com.affytechnologies.faire.dataaccess.entity.enums.RepositoryIndexGenerationStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.LocalDateTime;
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
@Table(name = "repository_index_generation", schema = "faire")
public class RepositoryIndexGeneration {

  @Id private String repositoryIndexGenerationId;

  @Version private long version;

  @Column(nullable = false)
  @Enumerated(EnumType.STRING)
  private GitProvider gitProvider;

  @Column(nullable = false)
  private String repoKey;

  private String indexedCommitSha;

  private String indexFingerprint;

  @Column(nullable = false)
  @Enumerated(EnumType.STRING)
  private RepositoryIndexGenerationStatus status;

  @Column(nullable = false)
  private int expectedChunks;

  @Column(nullable = false)
  private String embeddingModel;

  @Column(nullable = false)
  private int embeddingDimensions;

  @Column(nullable = false)
  private LocalDateTime createdAt;

  private LocalDateTime activatedAt;
}
