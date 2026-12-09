package com.affytechnologies.faire.config.properties;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class SlackTaskQueuePropertiesTest {

  @Test
  void acceptsDefaultQueueTimings() {
    SlackTaskQueueProperties properties = new SlackTaskQueueProperties();

    assertThatCode(properties::validate).doesNotThrowAnyException();
  }

  @Test
  void rejectsNonPositivePollInterval() {
    SlackTaskQueueProperties properties = new SlackTaskQueueProperties();
    properties.setPollInterval(Duration.ZERO);

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("FAIRE_AGENT_QUEUE_POLL_INTERVAL");
  }

  @Test
  void rejectsNonPositiveRetentionPeriod() {
    SlackTaskQueueProperties properties = new SlackTaskQueueProperties();
    properties.setRetentionPeriod(Duration.ZERO);

    assertThatThrownBy(properties::validate)
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("FAIRE_AGENT_QUEUE_RETENTION_PERIOD");
  }
}
