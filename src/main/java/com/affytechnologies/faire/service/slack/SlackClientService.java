package com.affytechnologies.faire.service.slack;

import com.affytechnologies.faire.config.properties.ExternalOperationProperties;
import com.affytechnologies.faire.config.properties.SlackProperties;
import com.slack.api.Slack;
import com.slack.api.SlackConfig;
import com.slack.api.methods.MethodsClient;
import com.slack.api.util.http.SlackHttpClient;
import jakarta.annotation.PreDestroy;
import okhttp3.OkHttpClient;
import org.springframework.stereotype.Service;

@Service
public class SlackClientService {

  private final SlackProperties properties;
  private final Slack slack;

  public SlackClientService(
      SlackProperties properties, ExternalOperationProperties externalOperationProperties) {
    this.properties = properties;
    SlackConfig config = new SlackConfig();
    config.setHttpClientReadTimeoutMillis(
        Math.toIntExact(externalOperationProperties.getHttpReadTimeout().toMillis()));
    config.setHttpClientWriteTimeoutMillis(
        Math.toIntExact(externalOperationProperties.getHttpReadTimeout().toMillis()));
    config.setHttpClientCallTimeoutMillis(
        Math.toIntExact(externalOperationProperties.getSlackRequestTimeout().toMillis()));
    OkHttpClient okHttpClient =
        SlackHttpClient.buildOkHttpClient(config).newBuilder()
            .connectTimeout(externalOperationProperties.getHttpConnectTimeout())
            .readTimeout(externalOperationProperties.getHttpReadTimeout())
            .writeTimeout(externalOperationProperties.getHttpReadTimeout())
            .callTimeout(externalOperationProperties.getSlackRequestTimeout())
            .retryOnConnectionFailure(false)
            .build();
    SlackHttpClient slackHttpClient = new SlackHttpClient(okHttpClient);
    slackHttpClient.setConfig(config);
    this.slack = Slack.getInstance(config, slackHttpClient);
  }

  public MethodsClient readClient() {
    String token =
        properties.isPollingMode() && !isBlank(properties.getUserToken())
            ? properties.getUserToken()
            : properties.getBotToken();
    return slack.methods(token);
  }

  public MethodsClient postClient() {
    return slack.methods(properties.getBotToken());
  }

  Slack slack() {
    return slack;
  }

  @PreDestroy
  void close() throws Exception {
    slack.close();
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
