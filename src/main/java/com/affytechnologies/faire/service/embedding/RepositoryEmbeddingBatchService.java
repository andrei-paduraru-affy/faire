package com.affytechnologies.faire.service.embedding;

import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import com.affytechnologies.faire.dataaccess.dto.EmbeddingInputType;
import com.affytechnologies.faire.dataaccess.dto.EmbeddingResult;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class RepositoryEmbeddingBatchService {

  private final RepositoryIndexProperties properties;
  private final List<EmbeddingClient> embeddingClients;

  private EmbeddingClient embeddingClient() {
    RepositoryIndexProperties.EmbeddingProvider provider = properties.resolvedEmbeddingProvider();
    return embeddingClients.stream()
        .filter(client -> client.provider() == provider)
        .findFirst()
        .orElseThrow(
            () ->
                new BusinessException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "No embedding client is available for provider " + provider.value() + "."));
  }

  public List<EmbeddingResult> createEmbeddings(
      List<String> inputs, EmbeddingInputType inputType) {
    if (inputs == null || inputs.isEmpty()) {
      return List.of();
    }

    EmbeddingClient client = embeddingClient();

    int batchSize = properties.getEmbeddingBatchSize();
    List<EmbeddingResult> embeddings = new ArrayList<>(inputs.size());
    for (int start = 0; start < inputs.size(); start += batchSize) {
      int end = Math.min(inputs.size(), start + batchSize);
      List<EmbeddingResult> batch =
          client.createEmbeddings(inputs.subList(start, end), inputType);
      validateBatch(batch, end - start);
      for (int index = 0; index < batch.size(); index++) {
        embeddings.add(new EmbeddingResult(start + index, batch.get(index).embedding()));
      }
    }
    return embeddings;
  }

  private void validateBatch(List<EmbeddingResult> batch, int expectedSize) {
    if (batch == null || batch.size() != expectedSize) {
      throw new BusinessException(
          HttpStatus.BAD_GATEWAY,
          "Embedding response size mismatch. expected="
              + expectedSize
              + " actual="
              + (batch == null ? 0 : batch.size()));
    }
    for (int index = 0; index < batch.size(); index++) {
      EmbeddingResult result = batch.get(index);
      if (result.index() != index) {
        throw new BusinessException(
            HttpStatus.BAD_GATEWAY, "Embedding response indexes are not contiguous.");
      }
      if (result.embedding() == null
          || result.embedding().size() != properties.getEmbeddingDimensions()) {
        throw new BusinessException(
            HttpStatus.BAD_GATEWAY,
            "Embedding dimensions must be " + properties.getEmbeddingDimensions() + ".");
      }
      if (result.embedding().stream().anyMatch(value -> value == null || !Double.isFinite(value))) {
        throw new BusinessException(
            HttpStatus.BAD_GATEWAY, "Embedding response contains a non-finite value.");
      }
    }
  }
}
