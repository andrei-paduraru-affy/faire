package com.affytechnologies.faire.service.external;

import com.affytechnologies.faire.config.properties.ExternalOperationProperties;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

@Service
@RequiredArgsConstructor
@Slf4j
public class ExternalOperationRetryService {

  private final ExternalOperationProperties properties;

  public <T> T executeHttp(String operationName, Supplier<T> operation) {
    return execute(operationName, operation, this::isTransientHttpFailure);
  }

  public <T> T executeTransient(String operationName, Supplier<T> operation) {
    return execute(operationName, operation, this::isTransientFailure);
  }

  private <T> T execute(
      String operationName, Supplier<T> operation, Predicate<RuntimeException> retryCondition) {
    int maxAttempts = properties.getRetryMaxAttempts();
    for (int attempt = 1; ; attempt++) {
      try {
        return operation.get();
      } catch (RuntimeException exception) {
        if (attempt >= maxAttempts || !retryCondition.test(exception)) {
          throw exception;
        }
        Duration delay = retryDelay(attempt);
        log.warn(
            "External operation will retry operation={} attempt={} maxAttempts={} delayMs={} errorType={}",
            operationName,
            attempt,
            maxAttempts,
            delay.toMillis(),
            exception.getClass().getSimpleName());
        sleep(operationName, delay);
      }
    }
  }

  private boolean isTransientHttpFailure(RuntimeException exception) {
    Throwable current = exception;
    while (current != null) {
      if (current instanceof ResourceAccessException
          || current instanceof TransientExternalOperationException) {
        return true;
      }
      if (current instanceof RestClientResponseException responseException) {
        return responseException.getStatusCode().is5xxServerError()
            || responseException.getStatusCode().value() == HttpStatus.REQUEST_TIMEOUT.value()
            || responseException.getStatusCode().value() == HttpStatus.TOO_MANY_REQUESTS.value();
      }
      current = current.getCause();
    }
    return false;
  }

  private boolean isTransientFailure(RuntimeException exception) {
    Throwable current = exception;
    while (current != null) {
      if (current instanceof TransientExternalOperationException) {
        return true;
      }
      current = current.getCause();
    }
    return false;
  }

  private Duration retryDelay(int failedAttempt) {
    long initialMillis = properties.getRetryInitialDelay().toMillis();
    long maxMillis = properties.getRetryMaxDelay().toMillis();
    int shift = Math.min(Math.max(0, failedAttempt - 1), 30);
    long exponentialMillis =
        initialMillis > (Long.MAX_VALUE >> shift)
            ? Long.MAX_VALUE
            : initialMillis << shift;
    long cappedMillis = Math.min(exponentialMillis, maxMillis);
    long minimumMillis = Math.max(1, cappedMillis / 2);
    long jitteredMillis =
        minimumMillis >= cappedMillis
            ? cappedMillis
            : ThreadLocalRandom.current().nextLong(minimumMillis, cappedMillis + 1);
    return Duration.ofMillis(jitteredMillis);
  }

  private void sleep(String operationName, Duration delay) {
    try {
      Thread.sleep(delay);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new BusinessException(
          HttpStatus.SERVICE_UNAVAILABLE,
          "Interrupted while waiting to retry external operation: " + operationName, exception);
    }
  }
}
