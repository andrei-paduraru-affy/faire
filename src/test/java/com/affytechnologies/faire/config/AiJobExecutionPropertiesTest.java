package com.affytechnologies.faire.config.properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import com.affytechnologies.faire.config.properties.AiJobExecutionProperties;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import org.junit.jupiter.api.Test;

class AiJobExecutionPropertiesTest {

  @Test
  void initializesAUniqueWorkerIdWhenNoneIsConfigured() {
    AiJobExecutionProperties properties = new AiJobExecutionProperties();

    assertThatCode(properties::validate).doesNotThrowAnyException();
    assertThat(properties.getWorkerId()).isNotBlank();
  }

  @Test
  void rejectsHeartbeatThatCannotRenewBeforeTheLeaseExpires() {
    AiJobExecutionProperties properties = new AiJobExecutionProperties();
    properties.setLeaseDuration(Duration.ofSeconds(30));
    properties.setHeartbeatInterval(Duration.ofSeconds(30));

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("must be shorter");
  }
}
