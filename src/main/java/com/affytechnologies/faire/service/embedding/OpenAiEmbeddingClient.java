package com.affytechnologies.faire.service.embedding;

import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import com.affytechnologies.faire.config.properties.RepositoryIndexProperties.EmbeddingProvider;
import com.affytechnologies.faire.dataaccess.dto.EmbeddingInputType;
import com.affytechnologies.faire.dataaccess.dto.EmbeddingResult;
import com.affytechnologies.faire.service.external.ExternalOperationRetryService;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
@Slf4j
public class OpenAiEmbeddingClient implements EmbeddingClient {

  private final RepositoryIndexProperties properties;
  private final ExternalOperationRetryService retryService;
  private final RestClient restClient;

  public OpenAiEmbeddingClient(
      RepositoryIndexProperties properties,
      ExternalOperationRetryService retryService,
      RestClient.Builder restClientBuilder) {
    this.properties = properties;
    this.retryService = retryService;
    this.restClient =
        restClientBuilder.clone().baseUrl(properties.getOpenaiApiBaseUrl()).build();
  }

  @Override
  public EmbeddingProvider provider() {
    return EmbeddingProvider.OPENAI;
  }

  /** OpenAI has no query/document distinction, so {@code inputType} is accepted and ignored. */
  @Override
  public List<EmbeddingResult> createEmbeddings(
      List<String> inputs, EmbeddingInputType inputType) {
    if (inputs == null || inputs.isEmpty()) {
      return List.of();
    }

    Instant startedAt = Instant.now();
    int totalChars = inputs.stream().mapToInt(String::length).sum();
    log.info(
        "OpenAI embedding request started model={} dimensions={} inputs={} totalChars={}",
        properties.getEmbeddingModel(),
        properties.getEmbeddingDimensions(),
        inputs.size(),
        totalChars);

    OpenAiEmbeddingRequest request =
        new OpenAiEmbeddingRequest(
            properties.getEmbeddingModel(), inputs, "float", properties.getEmbeddingDimensions());

    OpenAiEmbeddingResponse response =
        retryService.executeHttp(
            "openai.embeddings",
            () ->
                restClient
                    .post()
                    .uri("/embeddings")
                    .headers(headers -> headers.setBearerAuth(properties.getOpenaiApiKey()))
                    .body(request)
                    .retrieve()
                    .body(OpenAiEmbeddingResponse.class));

    if (response == null || response.data() == null) {
      log.warn(
          "OpenAI embeddings response was empty model={} inputs={} durationMs={}",
          properties.getEmbeddingModel(),
          inputs.size(),
          Duration.between(startedAt, Instant.now()).toMillis());
      return List.of();
    }

    log.info(
        "OpenAI embedding request finished model={} inputs={} embeddings={} durationMs={}",
        properties.getEmbeddingModel(),
        inputs.size(),
        response.data().size(),
        Duration.between(startedAt, Instant.now()).toMillis());

    return response.data().stream()
        .sorted(Comparator.comparing(OpenAiEmbeddingData::index))
        .map(data -> new EmbeddingResult(data.index(), data.embedding()))
        .toList();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  private record OpenAiEmbeddingRequest(
      String model,
      List<String> input,
      @JsonProperty("encoding_format") String encodingFormat,
      Integer dimensions) {}

  private record OpenAiEmbeddingResponse(List<OpenAiEmbeddingData> data) {}

  private record OpenAiEmbeddingData(int index, List<Double> embedding) {}
}
