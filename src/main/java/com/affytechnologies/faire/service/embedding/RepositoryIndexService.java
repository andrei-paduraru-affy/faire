package com.affytechnologies.faire.service.embedding;

import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import com.affytechnologies.faire.config.properties.RepositoryIndexProperties.RepositoryConfig;
import com.affytechnologies.faire.dataaccess.dto.EmbeddingResult;
import com.affytechnologies.faire.dataaccess.dto.RepositoryIndexChunk;
import com.affytechnologies.faire.dataaccess.entity.RepositoryEmbedding;
import com.affytechnologies.faire.dataaccess.entity.RepositoryIndexGeneration;
import com.affytechnologies.faire.dataaccess.entity.enums.GitProvider;
import com.affytechnologies.faire.dataaccess.entity.enums.RepositoryIndexGenerationStatus;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import com.affytechnologies.faire.dataaccess.repository.RepositoryEmbeddingRepository;
import com.affytechnologies.faire.dataaccess.repository.RepositoryIndexGenerationRepository;
import com.affytechnologies.faire.service.external.ExternalProcessService;
import com.affytechnologies.faire.service.external.ExternalProcessService.ProcessResult;
import com.affytechnologies.faire.service.git.GitClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class RepositoryIndexService {

  private final RepositoryIndexProperties properties;
  private final GitClient gitClient;
  private final RepositoryIndexGovernanceService governanceService;
  private final RepositoryIndexChunkerService chunkerService;
  private final RepositoryEmbeddingBatchService embeddingBatchService;
  private final RepositoryIndexFingerprintService fingerprintService;
  private final RepositoryEmbeddingRepository repositoryEmbeddingRepository;
  private final RepositoryIndexGenerationRepository generationRepository;
  private final RepositoryIndexGenerationService generationService;
  private final ObjectMapper objectMapper;
  private final ExternalProcessService externalProcessService;
  private final AtomicBoolean rebuildInProgress = new AtomicBoolean(false);

  public void rebuildAll() {
    if (!rebuildInProgress.compareAndSet(false, true)) {
      log.info("Repository embedding rebuild skipped because another rebuild is already running");
      return;
    }

    try {
      rebuildAllInternal();
    } finally {
      rebuildInProgress.set(false);
    }
  }

  private void rebuildAllInternal() {
    if (!properties.isEnabled()) {
      log.info("Repository indexing disabled by configuration");
      return;
    }
    if (isBlank(properties.resolvedEmbeddingApiKey())) {
      log.warn(
          "Repository indexing skipped because no API key is configured for embedding provider {}",
          properties.resolvedEmbeddingProvider().value());
      return;
    }
    List<RepositoryConfig> resolvedRepositories = gitClient.resolveRepositories();
    List<RepositoryConfig> repositories =
        governanceService.filterAllowedRepositories(resolvedRepositories);
    int deniedRepositories = resolvedRepositories.size() - repositories.size();
    if (deniedRepositories > 0) {
      log.warn(
          "Repository indexing excluded repositories not present in the allowlist count={}",
          deniedRepositories);
    }
    if (repositories.isEmpty()) {
      log.warn(
          "Repository indexing skipped because no repositories are explicitly configured or allowlisted");
      return;
    }

    Instant startedAt = Instant.now();
    log.info(
        "Starting repository embedding rebuild repositories={} workspaceRoot={} model={} dimensions={} maxChunksPerRepository={}",
        repositories.size(),
        resolvePath(properties.getWorkspaceRoot()),
        properties.getEmbeddingModel(),
        properties.getEmbeddingDimensions(),
        properties.getMaxChunksPerRepository());
    repositories.forEach(this::rebuildRepository);
    log.info(
        "Repository embedding rebuild finished durationMs={}",
        Duration.between(startedAt, Instant.now()).toMillis());
  }

  private void rebuildRepository(RepositoryConfig repository) {
    validateRepository(repository);
    Path workspace = providerWorkspaceRoot().resolve(repository.getKey());
    Instant startedAt = Instant.now();

    try {
      log.info(
          "Repository indexing started provider={} repoKey={} repoName={} repositoryId={} workspace={}",
          gitClient.provider(),
          repository.getKey(),
          repository.getName(),
          repository.getRepositoryId(),
          workspace);
      PreparedRepository preparedRepository = prepareRepository(repository, workspace);
      log.info(
          "Repository workspace ready repoKey={} workspace={} commit={}",
          repository.getKey(),
          workspace,
          shortCommit(preparedRepository.commitSha()));

      String indexFingerprint =
          fingerprintService.createFingerprint(repository, preparedRepository.commitSha());

      if (shouldSkipIndexing(
          repository, preparedRepository, indexFingerprint, startedAt)) {
        return;
      }

      List<RepositoryIndexChunk> chunks =
          chunkerService.buildChunks(repository, preparedRepository.workspace());
      if (chunks.isEmpty()) {
        log.warn("Repository index produced no chunks repoKey={}", repository.getKey());
        return;
      }

      logChunkStats(repository, chunks);
      log.info(
          "Requesting repository embeddings repoKey={} chunks={} model={} dimensions={}",
          repository.getKey(),
          chunks.size(),
          properties.getEmbeddingModel(),
          properties.getEmbeddingDimensions());
      List<EmbeddingResult> embeddings =
          embeddingBatchService.createEmbeddings(
              chunks.stream().map(RepositoryIndexChunk::content).toList(),
              com.affytechnologies.faire.dataaccess.dto.EmbeddingInputType.DOCUMENT);
      validateEmbeddingResponse(chunks, embeddings);
      String generationId =
          activateRepositoryGeneration(
              repository, preparedRepository, indexFingerprint, chunks, embeddings);
      log.info(
          "Repository indexed repoKey={} commit={} generation={} chunks={} stored={} durationMs={}",
          repository.getKey(),
          shortCommit(preparedRepository.commitSha()),
          generationId,
          chunks.size(),
          repositoryEmbeddingRepository.countByIndexGenerationId(generationId),
          Duration.between(startedAt, Instant.now()).toMillis());
    } catch (Exception ex) {
      log.error(
          "Repository indexing failed repoKey={} durationMs={}",
          repository.getKey(),
          Duration.between(startedAt, Instant.now()).toMillis(),
          ex);
    }
  }

  private boolean shouldSkipIndexing(
      RepositoryConfig repository,
      PreparedRepository preparedRepository,
      String indexFingerprint,
      Instant startedAt) {
    Optional<RepositoryIndexGeneration> activeGeneration =
        generationRepository.findFirstByGitProviderAndRepoKeyAndStatus(
            gitClient.provider(), repository.getKey(), RepositoryIndexGenerationStatus.ACTIVE);
    if (activeGeneration.isEmpty()) {
      log.info(
          "Repository indexing will refresh repoKey={} reason=never_indexed currentCommit={} durationMs={}",
          repository.getKey(),
          shortCommit(preparedRepository.commitSha()),
          Duration.between(startedAt, Instant.now()).toMillis());
      return false;
    }

    RepositoryIndexGeneration generation = activeGeneration.get();
    if (!preparedRepository.commitSha().equals(generation.getIndexedCommitSha())) {
      log.info(
          "Repository indexing will refresh repoKey={} reason=commit_changed indexedCommit={} currentCommit={} durationMs={}",
          repository.getKey(),
          shortCommit(generation.getIndexedCommitSha()),
          shortCommit(preparedRepository.commitSha()),
          Duration.between(startedAt, Instant.now()).toMillis());
      return false;
    }

    if (!indexFingerprint.equals(generation.getIndexFingerprint())) {
      log.info(
          "Repository indexing will refresh repoKey={} reason=index_configuration_changed commit={} durationMs={}",
          repository.getKey(),
          shortCommit(preparedRepository.commitSha()),
          Duration.between(startedAt, Instant.now()).toMillis());
      return false;
    }

    long indexedRecords =
        repositoryEmbeddingRepository.countByIndexGenerationId(
            generation.getRepositoryIndexGenerationId());
    if (indexedRecords != generation.getExpectedChunks()) {
      log.warn(
          "Repository indexing will refresh repoKey={} reason=active_generation_incomplete generation={} expectedRecords={} actualRecords={}",
          repository.getKey(),
          generation.getRepositoryIndexGenerationId(),
          generation.getExpectedChunks(),
          indexedRecords);
      return false;
    }
    log.info(
        "Repository indexing skipped repoKey={} reason=fingerprint_unchanged commit={} generation={} indexedRecords={} durationMs={}",
        repository.getKey(),
        shortCommit(preparedRepository.commitSha()),
        generation.getRepositoryIndexGenerationId(),
        indexedRecords,
        Duration.between(startedAt, Instant.now()).toMillis());
    return true;
  }

  private void logChunkStats(RepositoryConfig repository, List<RepositoryIndexChunk> chunks) {
    ChunkStats stats = ChunkStats.from(chunks);
    log.info(
        "Repository chunks prepared repoKey={} chunks={} fileChunks={} repositoryMapChunks={} totalChars={}",
        repository.getKey(),
        chunks.size(),
        stats.fileChunks(),
        stats.repositoryMapChunks(),
        stats.totalChars());
  }

  private void validateEmbeddingResponse(
      List<RepositoryIndexChunk> chunks, List<EmbeddingResult> embeddings) {
    if (embeddings.size() == chunks.size()) {
      return;
    }

    throw new BusinessException(
        HttpStatus.BAD_GATEWAY,
        "Embedding response size mismatch. chunks="
            + chunks.size()
            + " embeddings="
            + embeddings.size());
  }

  private String activateRepositoryGeneration(
      RepositoryConfig repository,
      PreparedRepository preparedRepository,
      String indexFingerprint,
      List<RepositoryIndexChunk> chunks,
      List<EmbeddingResult> embeddings)
      throws Exception {
    log.info(
        "Building repository index generation repoKey={} newRecords={}",
        repository.getKey(),
        embeddings.size());

    List<RepositoryEmbedding> records =
        toEntities(repository, preparedRepository.commitSha(), chunks, embeddings);
    return generationService.activateGeneration(
        gitClient.provider(),
        repository,
        preparedRepository.commitSha(),
        indexFingerprint,
        records,
        embeddings);
  }

  private List<RepositoryEmbedding> toEntities(
      RepositoryConfig repository,
      String indexedCommitSha,
      List<RepositoryIndexChunk> chunks,
      List<EmbeddingResult> embeddings)
      throws Exception {
    List<RepositoryEmbedding> records = new ArrayList<>();
    LocalDateTime indexedAt = LocalDateTime.now(ZoneOffset.UTC);
    for (int i = 0; i < chunks.size(); i++) {
      RepositoryIndexChunk chunk = chunks.get(i);
      EmbeddingResult embedding = embeddings.get(i);
      records.add(toEntity(repository, chunk, embedding.embedding(), indexedCommitSha, indexedAt));
    }
    return records;
  }

  private RepositoryEmbedding toEntity(
      RepositoryConfig repository,
      RepositoryIndexChunk chunk,
      List<Double> embedding,
      String indexedCommitSha,
      LocalDateTime indexedAt)
      throws Exception {
    return RepositoryEmbedding.builder()
        .repoKey(repository.getKey())
        .repoName(repository.getName())
        .repositoryUrl(repository.getUrl())
        .gitProvider(gitClient.provider())
        .repositoryId(repository.getRepositoryId())
        .sourceType(chunk.sourceType())
        .sourcePath(chunk.sourcePath())
        .contentHash(hash(chunk.content()))
        .indexedCommitSha(indexedCommitSha)
        .contentText(chunk.content())
        .embeddingModel(properties.getEmbeddingModel())
        .embeddingDimensions(embedding.size())
        .embeddingJson(objectMapper.writeValueAsString(embedding))
        .indexedAt(indexedAt)
        .build();
  }

  private PreparedRepository prepareRepository(RepositoryConfig repository, Path workspace)
      throws IOException, InterruptedException {
    migrateLegacyGitLabWorkspace(repository, workspace);
    Files.createDirectories(workspace.getParent());
    if (Files.exists(workspace.resolve(".git"))) {
      log.info("Updating existing repository index workspace repoKey={}", repository.getKey());
      runGit(workspace, List.of("git", "remote", "set-url", "origin", repository.getUrl()));
      runGit(workspace, List.of("git", "fetch", "--quiet", "--all", "--prune"));
      runGit(workspace, List.of("git", "reset", "--quiet", "--hard", "origin/HEAD"));
      String commitSha = currentCommitSha(workspace);
      log.info(
          "Existing repository index workspace updated repoKey={} commit={}",
          repository.getKey(),
          shortCommit(commitSha));
      return new PreparedRepository(workspace, commitSha);
    }

    log.info(
        "Cloning repository for index repoKey={} workspace={}", repository.getKey(), workspace);
    deleteRecursively(workspace);
    runGit(
        workspace.getParent(),
        List.of(
            "git",
            "clone",
            "--quiet",
            repository.getUrl(),
            workspace.getFileName().toString()));
    String commitSha = currentCommitSha(workspace);
    log.info(
        "Repository cloned for index repoKey={} commit={}",
        repository.getKey(),
        shortCommit(commitSha));
    return new PreparedRepository(workspace, commitSha);
  }

  private String currentCommitSha(Path workspace) throws IOException, InterruptedException {
    return runGit(workspace, List.of("git", "rev-parse", "HEAD")).trim();
  }

  private String runGit(Path workingDirectory, List<String> command)
      throws IOException, InterruptedException {
    log.debug("Running git command cwd={} command={}", workingDirectory, sanitizeCommand(command));
    ProcessBuilder processBuilder = new ProcessBuilder(command);
    processBuilder.directory(workingDirectory.toFile());
    processBuilder.redirectErrorStream(true);
    Path askPassScript = configureGitAuthentication(processBuilder);
    try {
      ProcessResult result =
          externalProcessService.executeGit(
              processBuilder, "Repository index Git command exceeded its timeout.");
      if (result.exitCode() != 0) {
        throw new BusinessException(
            HttpStatus.BAD_GATEWAY,
            "Git command failed exitCode="
                + result.exitCode()
                + " output="
                + result.output());
      }
      return result.output();
    } finally {
      Files.deleteIfExists(askPassScript);
    }
  }

  private Path configureGitAuthentication(ProcessBuilder processBuilder) throws IOException {
    var credentials = gitClient.credentials();
    Path askPassScript = Files.createTempFile("faire-git-askpass-", ".sh");
    Files.writeString(
        askPassScript,
        """
        #!/bin/sh
        case "$1" in
          *Username*) printf '%s\\n' "$GIT_USERNAME" ;;
          *Password*) printf '%s\\n' "$GIT_TOKEN" ;;
        esac
        """,
        StandardCharsets.UTF_8);
    Files.setPosixFilePermissions(
        askPassScript,
        Set.of(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE));
    processBuilder.environment().put("GIT_ASKPASS", askPassScript.toString());
    processBuilder.environment().put("GIT_TERMINAL_PROMPT", "0");
    processBuilder.environment().put("GIT_USERNAME", credentials.username());
    processBuilder.environment().put("GIT_TOKEN", credentials.token());
    return askPassScript;
  }

  private List<String> sanitizeCommand(List<String> command) {
    return command.stream().map(this::maskCredentials).toList();
  }

  private String maskCredentials(String value) {
    if (value == null) {
      return null;
    }
    return value.replaceAll("https://[^/@]+:[^/@]+@", "https://***:***@");
  }

  private void validateRepository(RepositoryConfig repository) {
    if (isBlank(repository.getKey())
        || isBlank(repository.getName())
        || isBlank(repository.getUrl())
        || isBlank(repository.getRepositoryId())) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "Repository index entries require key, name, url, and repositoryId.");
    }
  }

  private Path providerWorkspaceRoot() {
    return resolvePath(properties.getWorkspaceRoot())
        .resolve(gitClient.provider().name().toLowerCase(Locale.ROOT));
  }

  private void migrateLegacyGitLabWorkspace(RepositoryConfig repository, Path workspace)
      throws IOException {
    if (gitClient.provider() != GitProvider.GITLAB
        || Files.exists(workspace)) {
      return;
    }
    Path legacyWorkspace = resolvePath(properties.getWorkspaceRoot()).resolve(repository.getKey());
    if (!Files.exists(legacyWorkspace)) {
      return;
    }
    Files.createDirectories(workspace.getParent());
    Files.move(legacyWorkspace, workspace);
    log.info(
        "Moved legacy repository index workspace repoKey={} from={} to={}",
        repository.getKey(),
        legacyWorkspace,
        workspace);
  }

  private Path resolvePath(Path path) {
    return Path.of("").toAbsolutePath().normalize().resolve(path).normalize();
  }

  private String hash(String value) throws Exception {
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
  }

  private String shortCommit(String commitSha) {
    if (isBlank(commitSha)) {
      return "unknown";
    }
    return commitSha.length() <= 8 ? commitSha : commitSha.substring(0, 8);
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  private void deleteRecursively(Path directory) {
    if (directory == null || !Files.exists(directory)) {
      return;
    }

    try (var paths = Files.walk(directory)) {
      paths
          .sorted((left, right) -> right.compareTo(left))
          .forEach(
              path -> {
                try {
                  Files.deleteIfExists(path);
                } catch (IOException ex) {
                  log.debug("Failed to delete repository index path path={}", path, ex);
                }
              });
    } catch (IOException ex) {
      log.debug(
          "Failed to walk repository index directory for deletion directory={}", directory, ex);
    }
  }

  private record PreparedRepository(Path workspace, String commitSha) {}

  private record ChunkStats(long fileChunks, long repositoryMapChunks, int totalChars) {
    private static ChunkStats from(List<RepositoryIndexChunk> chunks) {
      long fileChunks = chunks.stream().filter(chunk -> "file".equals(chunk.sourceType())).count();
      long repositoryMapChunks =
          chunks.stream().filter(chunk -> "repository-map".equals(chunk.sourceType())).count();
      int totalChars = chunks.stream().mapToInt(chunk -> chunk.content().length()).sum();
      return new ChunkStats(fileChunks, repositoryMapChunks, totalChars);
    }
  }
}
