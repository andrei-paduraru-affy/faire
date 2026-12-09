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
@ConfigurationProperties(prefix = "faire.external")
public class ExternalOperationProperties {

  private Duration httpConnectTimeout = Duration.ofSeconds(5);
  private Duration httpReadTimeout = Duration.ofSeconds(30);
  private Duration slackRequestTimeout = Duration.ofSeconds(30);
  private Duration gitCommandTimeout = Duration.ofMinutes(2);
  private Duration dockerCommandTimeout = Duration.ofSeconds(30);
  private Duration processTerminationGracePeriod = Duration.ofSeconds(5);
  private int retryMaxAttempts = 3;
  private Duration retryInitialDelay = Duration.ofMillis(500);
  private Duration retryMaxDelay = Duration.ofSeconds(5);
  private int maxCapturedOutputChars = 20_000;

  @PostConstruct
  void validate() {
    requirePositive(httpConnectTimeout, "FAIRE_EXTERNAL_HTTP_CONNECT_TIMEOUT");
    requirePositive(httpReadTimeout, "FAIRE_EXTERNAL_HTTP_READ_TIMEOUT");
    requirePositive(slackRequestTimeout, "FAIRE_EXTERNAL_SLACK_REQUEST_TIMEOUT");
    requirePositive(gitCommandTimeout, "FAIRE_EXTERNAL_GIT_COMMAND_TIMEOUT");
    requirePositive(dockerCommandTimeout, "FAIRE_EXTERNAL_DOCKER_COMMAND_TIMEOUT");
    requirePositive(
        processTerminationGracePeriod, "FAIRE_EXTERNAL_PROCESS_TERMINATION_GRACE_PERIOD");
    requirePositive(retryInitialDelay, "FAIRE_EXTERNAL_RETRY_INITIAL_DELAY");
    requirePositive(retryMaxDelay, "FAIRE_EXTERNAL_RETRY_MAX_DELAY");
    if (retryMaxAttempts < 1 || retryMaxAttempts > 10) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "FAIRE_EXTERNAL_RETRY_MAX_ATTEMPTS must be between 1 and 10.");
    }
    if (retryInitialDelay.compareTo(retryMaxDelay) > 0) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "FAIRE_EXTERNAL_RETRY_INITIAL_DELAY must not exceed FAIRE_EXTERNAL_RETRY_MAX_DELAY.");
    }
    if (maxCapturedOutputChars < 1) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "FAIRE_EXTERNAL_MAX_CAPTURED_OUTPUT_CHARS must be positive.");
    }
    requireIntegerMillis(httpReadTimeout, "FAIRE_EXTERNAL_HTTP_READ_TIMEOUT");
    requireIntegerMillis(slackRequestTimeout, "FAIRE_EXTERNAL_SLACK_REQUEST_TIMEOUT");
  }

  private void requirePositive(Duration value, String name) {
    if (value == null || value.isZero() || value.isNegative()) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR, name + " must be a positive duration.");
    }
  }

  private void requireIntegerMillis(Duration value, String name) {
    if (value.toMillis() > Integer.MAX_VALUE) {
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          name + " must not exceed " + Integer.MAX_VALUE + "ms.");
    }
  }
}
