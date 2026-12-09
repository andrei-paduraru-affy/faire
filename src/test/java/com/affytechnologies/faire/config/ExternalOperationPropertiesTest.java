package com.affytechnologies.faire.config.properties;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class ExternalOperationPropertiesTest {

  @Test
  void acceptsDefaultExternalOperationPolicy() {
    ExternalOperationProperties properties = new ExternalOperationProperties();

    assertThatCode(properties::validate).doesNotThrowAnyException();
  }

  @Test
  void rejectsUnboundedRetryCounts() {
    ExternalOperationProperties properties = new ExternalOperationProperties();
    properties.setRetryMaxAttempts(11);

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("FAIRE_EXTERNAL_RETRY_MAX_ATTEMPTS");
  }

  @Test
  void rejectsInitialRetryDelayAboveMaximum() {
    ExternalOperationProperties properties = new ExternalOperationProperties();
    properties.setRetryInitialDelay(Duration.ofSeconds(6));
    properties.setRetryMaxDelay(Duration.ofSeconds(5));

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("FAIRE_EXTERNAL_RETRY_INITIAL_DELAY");
  }
}
