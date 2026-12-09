package com.affytechnologies.faire.service.slack;

import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import com.affytechnologies.faire.service.external.ExternalOperationRetryService;
import com.affytechnologies.faire.service.external.TransientExternalOperationException;
import com.slack.api.methods.SlackApiException;
import com.slack.api.methods.SlackApiTextResponse;
import java.io.IOException;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SlackApiRetryService {

  private static final Set<String> TRANSIENT_SLACK_ERRORS =
      Set.of(
          "fatal_error",
          "internal_error",
          "ratelimited",
          "request_timeout",
          "service_unavailable");

  private final ExternalOperationRetryService retryService;

  public <T extends SlackApiTextResponse> T executeRead(
      String operationName, SlackReadOperation<T> operation) {
    return retryService.executeTransient(
        operationName,
        () -> {
          T response;
          try {
            response = operation.execute();
          } catch (IOException | SlackApiException exception) {
            throw new TransientExternalOperationException(
                operationName + " request failed.", exception);
          }
          if (response == null) {
            throw new TransientExternalOperationException(
                operationName + " returned an empty response.");
          }
          if (!response.isOk()) {
            if (TRANSIENT_SLACK_ERRORS.contains(response.getError())) {
              throw new TransientExternalOperationException(
                  operationName + " failed: " + response.getError());
            }
            throw new BusinessException(
                HttpStatus.BAD_GATEWAY, operationName + " failed: " + response.getError());
          }
          return response;
        });
  }

  @FunctionalInterface
  public interface SlackReadOperation<T extends SlackApiTextResponse> {
    T execute() throws IOException, SlackApiException;
  }
}
