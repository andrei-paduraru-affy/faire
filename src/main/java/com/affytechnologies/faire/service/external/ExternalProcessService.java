package com.affytechnologies.faire.service.external;

import com.affytechnologies.faire.config.properties.ExternalOperationProperties;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class ExternalProcessService {

  private static final String TRUNCATION_MARKER = "[... output truncated ...]\n";

  private final ExternalOperationProperties properties;

  public ProcessResult executeGit(ProcessBuilder processBuilder, String timeoutMessage)
      throws IOException, InterruptedException {
    return execute(processBuilder, properties.getGitCommandTimeout(), timeoutMessage);
  }

  public ProcessResult executeDocker(ProcessBuilder processBuilder, String timeoutMessage)
      throws IOException, InterruptedException {
    return execute(processBuilder, properties.getDockerCommandTimeout(), timeoutMessage);
  }

  public ProcessResult execute(
      ProcessBuilder processBuilder, Duration timeout, String timeoutMessage)
      throws IOException, InterruptedException {
    processBuilder.redirectErrorStream(true);
    Process process = processBuilder.start();
    return await(process, Instant.now().plus(timeout), timeoutMessage);
  }

  public ProcessResult await(Process process, Instant deadline, String timeoutMessage)
      throws IOException, InterruptedException {
    ExecutorService outputExecutor = Executors.newVirtualThreadPerTaskExecutor();
    Future<String> outputFuture = outputExecutor.submit(() -> readBoundedOutput(process));
    try {
      long remainingMillis = Duration.between(Instant.now(), deadline).toMillis();
      boolean completed =
          remainingMillis > 0
              && process.waitFor(Math.max(1, remainingMillis), TimeUnit.MILLISECONDS);
      if (!completed) {
        log.error("External process exceeded deadline reason={}", timeoutMessage);
        terminate(process);
        outputFuture.cancel(true);
        throw new BusinessException(HttpStatus.GATEWAY_TIMEOUT, timeoutMessage);
      }
      return new ProcessResult(process.exitValue(), capturedOutput(outputFuture));
    } catch (InterruptedException exception) {
      terminate(process);
      outputFuture.cancel(true);
      Thread.currentThread().interrupt();
      throw exception;
    } finally {
      outputExecutor.shutdownNow();
    }
  }

  private String readBoundedOutput(Process process) throws IOException {
    int maxChars = properties.getMaxCapturedOutputChars();
    StringBuilder tail = new StringBuilder(maxChars);
    boolean truncated = false;
    char[] buffer = new char[Math.min(4_096, maxChars)];
    try (InputStreamReader reader =
        new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)) {
      int read;
      while ((read = reader.read(buffer)) != -1) {
        int overflow = tail.length() + read - maxChars;
        if (overflow > 0) {
          tail.delete(0, overflow);
          truncated = true;
        }
        tail.append(buffer, 0, read);
      }
    }
    if (!truncated) {
      return tail.toString();
    }
    if (maxChars <= TRUNCATION_MARKER.length()) {
      return TRUNCATION_MARKER.substring(0, maxChars);
    }
    int retainedTailChars = maxChars - TRUNCATION_MARKER.length();
    return TRUNCATION_MARKER + tail.substring(tail.length() - retainedTailChars);
  }

  private String capturedOutput(Future<String> outputFuture)
      throws IOException, InterruptedException {
    try {
      return outputFuture.get(
          properties.getProcessTerminationGracePeriod().toMillis(), TimeUnit.MILLISECONDS);
    } catch (ExecutionException exception) {
      if (exception.getCause() instanceof IOException ioException) {
        throw ioException;
      }
      throw new BusinessException(
          HttpStatus.INTERNAL_SERVER_ERROR,
          "Failed to capture external process output.",
          exception);
    } catch (TimeoutException exception) {
      outputFuture.cancel(true);
      throw new BusinessException(
          HttpStatus.GATEWAY_TIMEOUT, "Timed out while capturing external process output.");
    }
  }

  private void terminate(Process process) throws InterruptedException {
    if (!process.isAlive()) {
      return;
    }
    process.destroy();
    long graceMillis = properties.getProcessTerminationGracePeriod().toMillis();
    if (!process.waitFor(graceMillis, TimeUnit.MILLISECONDS)) {
      process.destroyForcibly();
      process.waitFor(graceMillis, TimeUnit.MILLISECONDS);
    }
  }

  public record ProcessResult(int exitCode, String output) {}
}
