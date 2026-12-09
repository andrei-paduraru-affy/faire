package com.affytechnologies.faire.config.properties;

import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import jakarta.annotation.PostConstruct;
import java.time.Duration;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "faire.agent.queue")
public class SlackTaskQueueProperties {

  private Duration pollInterval = Duration.ofSeconds(1);
  private Duration pollInitialDelay = Duration.ofSeconds(1);
  private Duration retryDelay = Duration.ofSeconds(5);
  private Duration retentionPeriod = Duration.ofDays(30);
  private Duration cleanupInterval = Duration.ofHours(6);

  @PostConstruct
  void validate() {
    requirePositive(pollInterval, "FAIRE_AGENT_QUEUE_POLL_INTERVAL");
    requireNonNegative(pollInitialDelay, "FAIRE_AGENT_QUEUE_POLL_INITIAL_DELAY");
    requirePositive(retryDelay, "FAIRE_AGENT_QUEUE_RETRY_DELAY");
    requirePositive(retentionPeriod, "FAIRE_AGENT_QUEUE_RETENTION_PERIOD");
    requirePositive(cleanupInterval, "FAIRE_AGENT_QUEUE_CLEANUP_INTERVAL");
  }

  private void requirePositive(Duration value, String name) {
    if (value == null || value.isZero() || value.isNegative()) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR, name + " must be a positive duration.");
    }
  }

  private void requireNonNegative(Duration value, String name) {
    if (value == null || value.isNegative()) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR, name + " must not be a negative duration.");
    }
  }
}
