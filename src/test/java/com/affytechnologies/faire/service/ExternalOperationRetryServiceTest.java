package com.affytechnologies.faire.service.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.affytechnologies.faire.config.properties.ExternalOperationProperties;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ExternalOperationRetryServiceTest {

  @Test
  void retriesTransientFailuresUpToTheConfiguredBound() {
    ExternalOperationRetryService service = service(3);
    AtomicInteger attempts = new AtomicInteger();

    String result =
        service.executeTransient(
            "test.operation",
            () -> {
              if (attempts.incrementAndGet() < 3) {
                throw new TransientExternalOperationException("temporary failure");
              }
              return "ok";
            });

    assertThat(result).isEqualTo("ok");
    assertThat(attempts).hasValue(3);
  }

  @Test
  void doesNotRetryPermanentFailures() {
    ExternalOperationRetryService service = service(3);
    AtomicInteger attempts = new AtomicInteger();

    assertThatThrownBy(
            () ->
                service.executeTransient(
                    "test.operation",
                    () -> {
                      attempts.incrementAndGet();
                      throw new IllegalArgumentException("permanent failure");
                    }))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(attempts).hasValue(1);
  }

  private ExternalOperationRetryService service(int maxAttempts) {
    ExternalOperationProperties properties = new ExternalOperationProperties();
    properties.setRetryMaxAttempts(maxAttempts);
    properties.setRetryInitialDelay(Duration.ofMillis(1));
    properties.setRetryMaxDelay(Duration.ofMillis(1));
    return new ExternalOperationRetryService(properties);
  }
}
