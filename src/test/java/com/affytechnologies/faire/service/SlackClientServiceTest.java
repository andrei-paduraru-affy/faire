package com.affytechnologies.faire.service.slack;

import static org.assertj.core.api.Assertions.assertThat;

import com.affytechnologies.faire.config.properties.ExternalOperationProperties;
import com.affytechnologies.faire.config.properties.SlackProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class SlackClientServiceTest {

  @Test
  void configuresSlackConnectReadAndRequestTimeouts() throws Exception {
    ExternalOperationProperties externalProperties = new ExternalOperationProperties();
    externalProperties.setHttpConnectTimeout(Duration.ofSeconds(2));
    externalProperties.setHttpReadTimeout(Duration.ofSeconds(3));
    externalProperties.setSlackRequestTimeout(Duration.ofSeconds(4));
    SlackClientService service = new SlackClientService(new SlackProperties(), externalProperties);

    try {
      assertThat(service.slack().getHttpClient().getOkHttpClient().connectTimeoutMillis())
          .isEqualTo(2_000);
      assertThat(service.slack().getHttpClient().getOkHttpClient().readTimeoutMillis())
          .isEqualTo(3_000);
      assertThat(service.slack().getHttpClient().getOkHttpClient().callTimeoutMillis())
          .isEqualTo(4_000);
    } finally {
      service.close();
    }
  }
}
