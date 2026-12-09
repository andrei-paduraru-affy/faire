package com.affytechnologies.faire.config.properties;

import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import jakarta.annotation.PostConstruct;
import java.time.Duration;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "faire.agent.job")
public class AiJobExecutionProperties {

  private String workerId;
  private Duration leaseDuration = Duration.ofMinutes(2);
  private Duration heartbeatInterval = Duration.ofSeconds(30);
  private Duration executionTimeout = Duration.ofMinutes(30);

  @PostConstruct
  void validate() {
    if (isBlank(workerId)) {
      workerId = UUID.randomUUID().toString();
    }
    if (workerId.length() > 218) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "FAIRE_AI_JOB_WORKER_ID must not exceed 218 characters.");
    }
    requirePositive(leaseDuration, "FAIRE_AI_JOB_LEASE_DURATION");
    requirePositive(heartbeatInterval, "FAIRE_AI_JOB_HEARTBEAT_INTERVAL");
    requirePositive(executionTimeout, "FAIRE_AI_JOB_EXECUTION_TIMEOUT");
    if (heartbeatInterval.compareTo(leaseDuration) >= 0) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "FAIRE_AI_JOB_HEARTBEAT_INTERVAL must be shorter than FAIRE_AI_JOB_LEASE_DURATION.");
    }
  }

  private void requirePositive(Duration value, String name) {
    if (value == null || value.isZero() || value.isNegative()) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR, name + " must be a positive duration.");
    }
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
