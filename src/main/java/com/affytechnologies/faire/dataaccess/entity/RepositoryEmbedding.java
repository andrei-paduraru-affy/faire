package com.affytechnologies.faire.dataaccess.entity;

import com.affytechnologies.faire.dataaccess.entity.enums.GitProvider;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
@Builder
@Entity
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "repository_embedding", schema = "faire")
public class RepositoryEmbedding {

  @Id
  @GeneratedValue(strategy = GenerationType.AUTO)
  private UUID repositoryEmbeddingId;

  @Column(nullable = false)
  private String indexGenerationId;

  @Column(nullable = false)
  private String repoKey;

  @Column(nullable = false)
  private String repoName;

  @Column(nullable = false, columnDefinition = "text")
  private String repositoryUrl;

  @Column(nullable = false)
  @Enumerated(EnumType.STRING)
  private GitProvider gitProvider;

  private String repositoryId;

  @Column(nullable = false)
  private String sourceType;

  @Column(nullable = false, columnDefinition = "text")
  private String sourcePath;

  @Column(nullable = false)
  private String contentHash;

  private String indexedCommitSha;

  @Column(nullable = false)
  private String embeddingModel;

  private Integer embeddingDimensions;

  @Column(nullable = false)
  private LocalDateTime indexedAt;

  @Column(nullable = false, columnDefinition = "text")
  private String contentText;

  @Column(nullable = false, columnDefinition = "text")
  private String embeddingJson;
}
