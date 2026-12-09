package com.affytechnologies.faire.service.slack;

import static org.assertj.core.api.Assertions.assertThat;

import com.affytechnologies.faire.config.properties.ExternalOperationProperties;
import com.affytechnologies.faire.service.external.ExternalOperationRetryService;
import com.slack.api.methods.response.auth.AuthTestResponse;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SlackApiRetryServiceTest {

  @Test
  void retriesTransientSlackReadErrors() {
    ExternalOperationProperties properties = new ExternalOperationProperties();
    properties.setRetryMaxAttempts(2);
    properties.setRetryInitialDelay(Duration.ofMillis(1));
    properties.setRetryMaxDelay(Duration.ofMillis(1));
    SlackApiRetryService service =
        new SlackApiRetryService(new ExternalOperationRetryService(properties));
    AtomicInteger attempts = new AtomicInteger();

    AuthTestResponse response =
        service.executeRead(
            "slack.auth.test",
            () -> {
              AuthTestResponse current = new AuthTestResponse();
              if (attempts.incrementAndGet() == 1) {
                current.setOk(false);
                current.setError("ratelimited");
              } else {
                current.setOk(true);
                current.setUserId("U123");
              }
              return current;
            });

    assertThat(response.getUserId()).isEqualTo("U123");
    assertThat(attempts).hasValue(2);
  }
}
