package com.affytechnologies.faire.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.affytechnologies.faire.config.properties.AiJobExecutionProperties;
import com.affytechnologies.faire.config.properties.AgentExecutionProperties;
import com.affytechnologies.faire.dataaccess.entity.enums.AiJobStatus;
import com.affytechnologies.faire.dataaccess.repository.AiJobRepository;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.affytechnologies.faire.service.ai.AiJobLeaseService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AiJobLeaseServiceTest {

  @Mock private AiJobRepository aiJobRepository;

  @Test
  void heartbeatRenewsTheLeaseWithoutExtendingPastTheExecutionDeadline() throws Exception {
    AiJobExecutionProperties properties = new AiJobExecutionProperties();
    properties.setHeartbeatInterval(Duration.ofMillis(5));
    properties.setLeaseDuration(Duration.ofHours(1));
    properties.setExecutionTimeout(Duration.ofHours(1));
    CountDownLatch heartbeatReceived = new CountDownLatch(1);
    when(aiJobRepository.renewExecutionLease(any(), any(), any(), any(), any()))
        .thenAnswer(
            invocation -> {
              heartbeatReceived.countDown();
              return 1;
            });
    AgentExecutionProperties agentExecutionProperties = new AgentExecutionProperties();
    agentExecutionProperties.setMaxParallelJobs(1);
    AiJobLeaseService service =
        new AiJobLeaseService(aiJobRepository, properties, agentExecutionProperties);
    UUID jobId = UUID.randomUUID();
    LocalDateTime deadline = LocalDateTime.now(ZoneOffset.UTC).plusSeconds(1);

    AiJobLeaseService.LeaseHeartbeat heartbeat =
        service.startHeartbeat(jobId, "worker:execution", deadline);
    assertThat(heartbeatReceived.await(1, TimeUnit.SECONDS)).isTrue();
    heartbeat.close();
    service.shutdown();

    ArgumentCaptor<LocalDateTime> leaseExpiryCaptor =
        ArgumentCaptor.forClass(LocalDateTime.class);
    verify(aiJobRepository, atLeastOnce())
        .renewExecutionLease(
            eq(jobId),
            eq(AiJobStatus.RUNNING),
            eq("worker:execution"),
            leaseExpiryCaptor.capture(),
            any());
    assertThat(leaseExpiryCaptor.getAllValues()).allMatch(deadline::equals);
  }
}
