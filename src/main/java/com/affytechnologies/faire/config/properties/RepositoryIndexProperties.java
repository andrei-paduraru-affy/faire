package com.affytechnologies.faire.config.properties;

import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import jakarta.annotation.PostConstruct;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "faire.repository-index")
public class RepositoryIndexProperties {

  /**
   * Default embedding width. The pgvector column is created at the configured width, so this is a
   * starting value rather than a hard limit.
   */
  public static final int DEFAULT_EMBEDDING_DIMENSIONS = 1536;

  private boolean enabled = true;
  private boolean indexOnStartup = true;
  private boolean refreshEnabled = true;
  private long refreshIntervalMs = 21_600_000;
  private long refreshInitialDelayMs = 1_800_000;
  private Path workspaceRoot = Path.of("workspaces/repository-index");
  private String embeddingProvider = "openai";
  private String openaiApiBaseUrl = "https://api.openai.com/v1";
  private String openaiApiKey;
  private String voyageApiBaseUrl = "https://api.voyageai.com/v1";
  private String voyageApiKey;
  private boolean discoverRepositories = true;
  private boolean includeArchivedRepositories;
  private int repositoriesPerPage = 100;
  private int maxDiscoveredRepositories = 100;
  private List<String> repositoryAllowlist = new ArrayList<>();
  private List<String> fileAllowlist =
      new ArrayList<>(
          List.of(
              "README*",
              "package.json",
              "pom.xml",
              "build.gradle*",
              "settings.gradle*",
              "tsconfig.json",
              "next.config*",
              "Dockerfile",
              "docs/**",
              "src/**",
              "app/**",
              "pages/**",
              "components/**",
              "features/**",
              "modules/**",
              "lib/**",
              "services/**",
              "controllers/**",
              "routes/**",
              "api/**",
              "server/**",
              "client/**",
              "shared/**",
              "ui/**"));
  private List<String> fileDenylist =
      new ArrayList<>(
          List.of(
              "**/.env",
              "**/.env.*",
              "**/*credential*",
              "**/*secret*",
              "**/*.pem",
              "**/*.key",
              "**/*.p12",
              "**/*.pfx",
              "**/id_rsa*",
              "**/id_ed25519*"));
  private String embeddingModel = "text-embedding-3-small";
  private Integer embeddingDimensions = DEFAULT_EMBEDDING_DIMENSIONS;
  private int embeddingBatchSize = 50;
  private int maxFileBytes = 200_000;
  private int maxChunkChars = 6_000;
  private int maxChunksPerRepository = 300;
  private int maxSourceFilesPerRepository = 200;
  private List<RepositoryConfig> repositories = new ArrayList<>();

  @PostConstruct
  void validate() {
    // Validate the provider name at startup. The credential is deliberately not required here:
    // indexing degrades to a warn-and-skip when it is absent, rather than blocking boot.
    resolvedEmbeddingProvider();
    if (embeddingDimensions == null || embeddingDimensions <= 0) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "FAIRE_REPOSITORY_INDEX_EMBEDDING_DIMENSIONS must be positive.");
    }
    requirePositive(embeddingBatchSize, "FAIRE_REPOSITORY_INDEX_EMBEDDING_BATCH_SIZE");
    requirePositive(maxFileBytes, "FAIRE_REPOSITORY_INDEX_MAX_FILE_BYTES");
    requirePositive(maxChunkChars, "FAIRE_REPOSITORY_INDEX_MAX_CHUNK_CHARS");
    requirePositive(maxChunksPerRepository, "FAIRE_REPOSITORY_INDEX_MAX_CHUNKS_PER_REPOSITORY");
    requirePositive(
        maxSourceFilesPerRepository,
        "FAIRE_REPOSITORY_INDEX_MAX_SOURCE_FILES_PER_REPOSITORY");
    if (enabled && (fileAllowlist == null || fileAllowlist.isEmpty())) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "FAIRE_REPOSITORY_INDEX_FILE_ALLOWLIST must contain at least one path pattern when repository indexing is enabled.");
    }
  }

  public EmbeddingProvider resolvedEmbeddingProvider() {
    String configured =
        embeddingProvider == null || embeddingProvider.isBlank()
            ? EmbeddingProvider.OPENAI.value
            : embeddingProvider;
    return java.util.Arrays.stream(EmbeddingProvider.values())
        .filter(provider -> provider.value.equals(configured.trim().toLowerCase(java.util.Locale.ROOT)))
        .findFirst()
        .orElseThrow(
            () ->
                new BusinessException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "FAIRE_REPOSITORY_INDEX_EMBEDDING_PROVIDER must be openai or voyage."));
  }

  /** Credential for the selected provider, or {@code null} when it is not configured. */
  public String resolvedEmbeddingApiKey() {
    return switch (resolvedEmbeddingProvider()) {
      case OPENAI -> openaiApiKey;
      case VOYAGE -> voyageApiKey;
    };
  }

  public enum EmbeddingProvider {
    OPENAI("openai"),
    VOYAGE("voyage");

    private final String value;

    EmbeddingProvider(String value) {
      this.value = value;
    }

    public String value() {
      return value;
    }
  }

  private void requirePositive(int value, String name) {
    if (value <= 0) {
      throw new BusinessException(HttpStatus.INTERNAL_SERVER_ERROR, name + " must be positive.");
    }
  }

  @Getter
  @Setter
  public static class RepositoryConfig {
    private String key;
    private String name;
    private String url;
    private String repositoryId;
    private String description;

    @Deprecated
    public String getProjectId() {
      return repositoryId;
    }

    @Deprecated
    public void setProjectId(String projectId) {
      this.repositoryId = projectId;
    }
  }
}
