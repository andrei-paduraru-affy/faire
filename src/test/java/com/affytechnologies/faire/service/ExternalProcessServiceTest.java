package com.affytechnologies.faire.service.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.affytechnologies.faire.config.properties.ExternalOperationProperties;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class ExternalProcessServiceTest {

  @Test
  void retainsOnlyTheConfiguredOutputTail() throws Exception {
    ExternalOperationProperties properties = new ExternalOperationProperties();
    properties.setMaxCapturedOutputChars(40);
    ExternalProcessService service = new ExternalProcessService(properties);

    ExternalProcessService.ProcessResult result =
        service.execute(
            new ProcessBuilder(
                "bash", "-c", "printf 'STARTabcdefghijklmnopqrstuvwxyz0123456789END'"),
            Duration.ofSeconds(2),
            "Process timed out.");

    assertThat(result.exitCode()).isZero();
    assertThat(result.output())
        .hasSize(40)
        .startsWith("[... output truncated ...]")
        .endsWith("END");
  }

  @Test
  void terminatesAProcessThatExceedsItsDeadline() throws Exception {
    ExternalOperationProperties properties = new ExternalOperationProperties();
    properties.setProcessTerminationGracePeriod(Duration.ofMillis(100));
    ExternalProcessService service = new ExternalProcessService(properties);
    Process process = new ProcessBuilder("bash", "-c", "sleep 5").start();

    assertThatThrownBy(
            () -> service.await(process, Instant.now().plusMillis(50), "Process timed out."))
        .isInstanceOf(BusinessException.class)
        .hasMessage("Process timed out.");
    assertThat(process.isAlive()).isFalse();
  }
}
