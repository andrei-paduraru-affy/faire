package com.affytechnologies.faire.service.embedding;

import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import com.affytechnologies.faire.config.properties.RepositoryIndexProperties.RepositoryConfig;
import com.affytechnologies.faire.dataaccess.dto.EmbeddingResult;
import com.affytechnologies.faire.dataaccess.entity.RepositoryEmbedding;
import com.affytechnologies.faire.dataaccess.entity.RepositoryIndexGeneration;
import com.affytechnologies.faire.dataaccess.entity.enums.GitProvider;
import com.affytechnologies.faire.dataaccess.entity.enums.RepositoryIndexGenerationStatus;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import com.affytechnologies.faire.dataaccess.repository.RepositoryEmbeddingRepository;
import com.affytechnologies.faire.dataaccess.repository.RepositoryIndexGenerationRepository;
import com.affytechnologies.faire.service.embedding.RepositoryEmbeddingVectorService.VectorUpdateResult;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class RepositoryIndexGenerationService {

  private final RepositoryIndexProperties properties;
  private final RepositoryIndexGenerationRepository generationRepository;
  private final RepositoryEmbeddingRepository embeddingRepository;
  private final RepositoryEmbeddingVectorService vectorService;
  private final JdbcTemplate jdbcTemplate;

  @Transactional
  public String activateGeneration(
      GitProvider gitProvider,
      RepositoryConfig repository,
      String commitSha,
      String indexFingerprint,
      List<RepositoryEmbedding> records,
      List<EmbeddingResult> embeddings) {
    validateInput(records, embeddings);
    acquireRepositoryLock(gitProvider, repository.getKey());

    List<RepositoryIndexGeneration> previousGenerations =
        generationRepository.findAllByGitProviderAndRepoKeyAndStatus(
            gitProvider, repository.getKey(), RepositoryIndexGenerationStatus.ACTIVE);
    String generationId = UUID.randomUUID().toString();
    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
    RepositoryIndexGeneration generation =
        RepositoryIndexGeneration.builder()
            .repositoryIndexGenerationId(generationId)
            .gitProvider(gitProvider)
            .repoKey(repository.getKey())
            .indexedCommitSha(commitSha)
            .indexFingerprint(indexFingerprint)
            .status(RepositoryIndexGenerationStatus.BUILDING)
            .expectedChunks(records.size())
            .embeddingModel(properties.getEmbeddingModel())
            .embeddingDimensions(properties.getEmbeddingDimensions())
            .createdAt(now)
            .build();
    generationRepository.saveAndFlush(generation);

    records.forEach(record -> record.setIndexGenerationId(generationId));
    List<RepositoryEmbedding> savedRecords = embeddingRepository.saveAll(records);
    embeddingRepository.flush();
    validateStoredRecords(generationId, records.size(), savedRecords.size());

    VectorUpdateResult vectorResult = vectorService.updateVectors(savedRecords, embeddings);
    if (vectorResult.vectorColumnAvailable()) {
      validateStoredVectors(generationId, records.size(), vectorResult.updatedRecords());
    }

    int superseded =
        generationRepository.supersedeActiveGenerations(
            gitProvider,
            repository.getKey(),
            RepositoryIndexGenerationStatus.ACTIVE,
            RepositoryIndexGenerationStatus.SUPERSEDED);
    if (superseded != previousGenerations.size()) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "Active repository index generation changed unexpectedly.");
    }
    int activated =
        generationRepository.activateGeneration(
            generationId,
            RepositoryIndexGenerationStatus.BUILDING,
            RepositoryIndexGenerationStatus.ACTIVE,
            now);
    if (activated != 1) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "New repository index generation could not be activated.");
    }

    List<String> previousGenerationIds =
        previousGenerations.stream()
            .map(RepositoryIndexGeneration::getRepositoryIndexGenerationId)
            .toList();
    if (!previousGenerationIds.isEmpty()) {
      embeddingRepository.deleteByIndexGenerationIdIn(previousGenerationIds);
      generationRepository.deleteAllByIdInBatch(previousGenerationIds);
    }
    return generationId;
  }

  private void validateInput(
      List<RepositoryEmbedding> records, List<EmbeddingResult> embeddings) {
    if (records == null || records.isEmpty()) {
      throw new BusinessException(
          HttpStatus.BAD_REQUEST, "Repository index generation must contain records.");
    }
    if (embeddings == null || embeddings.size() != records.size()) {
      throw new BusinessException(
          HttpStatus.BAD_REQUEST,
          "Repository index records and embeddings must have the same size.");
    }
    for (int index = 0; index < embeddings.size(); index++) {
      EmbeddingResult embedding = embeddings.get(index);
      if (embedding.index() != index) {
        throw new BusinessException(
            HttpStatus.BAD_REQUEST,
            "Repository embedding indexes must be contiguous and ordered.");
      }
      if (embedding.embedding() == null
          || embedding.embedding().size() != properties.getEmbeddingDimensions()) {
        throw new BusinessException(
            HttpStatus.BAD_REQUEST,
            "Repository embeddings must contain exactly "
                + properties.getEmbeddingDimensions()
                + " dimensions.");
      }
      if (embedding.embedding().stream()
          .anyMatch(value -> value == null || !Double.isFinite(value))) {
        throw new BusinessException(
            HttpStatus.BAD_REQUEST,
            "Repository embeddings must contain only finite values.");
      }
    }
  }

  private void validateStoredRecords(
      String generationId, int expectedRecords, int savedRecords) {
    long storedRecords = embeddingRepository.countByIndexGenerationId(generationId);
    if (savedRecords != expectedRecords || storedRecords != expectedRecords) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "Repository index generation record validation failed. expected="
              + expectedRecords
              + " saved="
              + savedRecords
              + " stored="
              + storedRecords);
    }
  }

  private void validateStoredVectors(
      String generationId, int expectedRecords, int updatedRecords) {
    long storedVectors = embeddingRepository.countVectorsByIndexGenerationId(generationId);
    if (updatedRecords != expectedRecords || storedVectors != expectedRecords) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "Repository index generation vector validation failed. expected="
              + expectedRecords
              + " updated="
              + updatedRecords
              + " stored="
              + storedVectors);
    }
  }

  private void acquireRepositoryLock(GitProvider gitProvider, String repoKey) {
    long lockKey = repositoryLockKey(gitProvider.name() + ":" + repoKey);
    jdbcTemplate.execute(
        (ConnectionCallback<Void>)
            connection -> {
              try (var statement =
                  connection.prepareStatement("select pg_advisory_xact_lock(?)")) {
                statement.setLong(1, lockKey);
                statement.execute();
              }
              return null;
            });
  }

  private long repositoryLockKey(String value) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256")
              .digest(value.getBytes(StandardCharsets.UTF_8));
      return ByteBuffer.wrap(digest).getLong();
    } catch (NoSuchAlgorithmException ex) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR, "SHA-256 is unavailable.", ex);
    }
  }
}
