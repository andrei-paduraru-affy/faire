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
public class VoyageEmbeddingClient implements EmbeddingClient {

  private final RepositoryIndexProperties properties;
  private final ExternalOperationRetryService retryService;
  private final RestClient restClient;

  public VoyageEmbeddingClient(
      RepositoryIndexProperties properties,
      ExternalOperationRetryService retryService,
      RestClient.Builder restClientBuilder) {
    this.properties = properties;
    this.retryService = retryService;
    this.restClient = restClientBuilder.clone().baseUrl(properties.getVoyageApiBaseUrl()).build();
  }

  @Override
  public EmbeddingProvider provider() {
    return EmbeddingProvider.VOYAGE;
  }

  @Override
  public List<EmbeddingResult> createEmbeddings(
      List<String> inputs, EmbeddingInputType inputType) {
    if (inputs == null || inputs.isEmpty()) {
      return List.of();
    }

    Instant startedAt = Instant.now();
    int totalChars = inputs.stream().mapToInt(String::length).sum();
    log.info(
        "Voyage embedding request started model={} dimensions={} inputType={} inputs={} totalChars={}",
        properties.getEmbeddingModel(),
        properties.getEmbeddingDimensions(),
        inputType.value(),
        inputs.size(),
        totalChars);

    VoyageEmbeddingRequest request =
        new VoyageEmbeddingRequest(
            properties.getEmbeddingModel(),
            inputs,
            inputType.value(),
            properties.getEmbeddingDimensions(),
            "float");

    VoyageEmbeddingResponse response =
        retryService.executeHttp(
            "voyage.embeddings",
            () ->
                restClient
                    .post()
                    .uri("/embeddings")
                    .headers(headers -> headers.setBearerAuth(properties.getVoyageApiKey()))
                    .body(request)
                    .retrieve()
                    .body(VoyageEmbeddingResponse.class));

    if (response == null || response.data() == null) {
      log.warn(
          "Voyage embeddings response was empty model={} inputs={} durationMs={}",
          properties.getEmbeddingModel(),
          inputs.size(),
          Duration.between(startedAt, Instant.now()).toMillis());
      return List.of();
    }

    log.info(
        "Voyage embedding request finished model={} inputs={} embeddings={} durationMs={}",
        properties.getEmbeddingModel(),
        inputs.size(),
        response.data().size(),
        Duration.between(startedAt, Instant.now()).toMillis());

    return response.data().stream()
        .sorted(Comparator.comparing(VoyageEmbeddingData::index))
        .map(data -> new EmbeddingResult(data.index(), data.embedding()))
        .toList();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  private record VoyageEmbeddingRequest(
      String model,
      List<String> input,
      @JsonProperty("input_type") String inputType,
      @JsonProperty("output_dimension") Integer outputDimension,
      @JsonProperty("output_dtype") String outputDtype) {}

  private record VoyageEmbeddingResponse(List<VoyageEmbeddingData> data) {}

  private record VoyageEmbeddingData(int index, List<Double> embedding) {}
}
