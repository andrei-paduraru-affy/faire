package com.affytechnologies.faire.service.embedding;

import com.affytechnologies.faire.dataaccess.dto.EmbeddingResult;
import com.affytechnologies.faire.dataaccess.entity.RepositoryEmbedding;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import com.affytechnologies.faire.dataaccess.repository.RepositoryEmbeddingRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class RepositoryEmbeddingVectorService {

  private final RepositoryEmbeddingRepository repositoryEmbeddingRepository;

  public VectorUpdateResult updateVectors(
      List<RepositoryEmbedding> records, List<EmbeddingResult> embeddings) {
    if (records == null || records.isEmpty()) {
      return new VectorUpdateResult(false, 0);
    }
    if (embeddings == null || records.size() != embeddings.size()) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "Cannot update pgvector embeddings because record and embedding counts differ.");
    }
    if (!repositoryEmbeddingRepository.existsEmbeddingVectorColumn()) {
      log.info("pgvector column unavailable; repository embeddings stored as JSON only");
      return new VectorUpdateResult(false, 0);
    }

    int updatedRecords = 0;
    for (int i = 0; i < records.size(); i++) {
      int updated =
          repositoryEmbeddingRepository.updateEmbeddingVector(
              records.get(i).getRepositoryEmbeddingId(),
              toPgVectorLiteral(embeddings.get(i).embedding()));
      if (updated != 1) {
        throw new BusinessException(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "A repository embedding vector could not be stored.");
      }
      updatedRecords += updated;
    }
    log.info("pgvector embeddings updated records={}", updatedRecords);
    return new VectorUpdateResult(true, updatedRecords);
  }

  boolean isPgVectorColumnAvailable() {
    try {
      return repositoryEmbeddingRepository.existsEmbeddingVectorColumn();
    } catch (DataAccessException ex) {
      log.warn("Unable to check pgvector column availability; using JSON embeddings only", ex);
      return false;
    }
  }

  String toPgVectorLiteral(List<Double> embedding) {
    if (embedding == null || embedding.isEmpty()) {
      throw new BusinessException(HttpStatus.BAD_REQUEST, "pgvector embedding cannot be empty.");
    }

    StringBuilder vector = new StringBuilder("[");
    for (int i = 0; i < embedding.size(); i++) {
      Double value = embedding.get(i);
      if (value == null || !Double.isFinite(value)) {
        throw new BusinessException(
            HttpStatus.BAD_REQUEST, "pgvector embedding contains a non-finite value.");
      }
      if (i > 0) {
        vector.append(',');
      }
      vector.append(value);
    }
    return vector.append(']').toString();
  }

  public record VectorUpdateResult(boolean vectorColumnAvailable, int updatedRecords) {}
}
