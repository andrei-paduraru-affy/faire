package com.affytechnologies.faire.service.slack;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.affytechnologies.faire.config.properties.AgentExecutionProperties;
import com.affytechnologies.faire.config.properties.AiJobExecutionProperties;
import com.affytechnologies.faire.config.properties.SlackProperties;
import com.affytechnologies.faire.config.properties.SlackTaskQueueProperties;
import com.affytechnologies.faire.dataaccess.repository.SlackTaskQueueClaimRepository;
import com.affytechnologies.faire.dataaccess.repository.SlackTaskQueueRepository;
import java.util.Optional;
import java.util.UUID;

import com.affytechnologies.faire.service.slack.SlackTaskQueueProcessor;
import com.affytechnologies.faire.service.slack.SlackTaskQueueWorkerService;
import org.junit.jupiter.api.Test;

class SlackTaskQueueWorkerServiceTest {

  @Test
  void claimsDurableTaskBeforeDispatchingIt() {
    SlackTaskQueueClaimRepository claimRepository = mock(SlackTaskQueueClaimRepository.class);
    SlackTaskQueueRepository queueRepository = mock(SlackTaskQueueRepository.class);
    SlackTaskQueueProcessor processor = mock(SlackTaskQueueProcessor.class);
    AiJobExecutionProperties executionProperties = new AiJobExecutionProperties();
    executionProperties.setWorkerId("worker-1");
    AgentExecutionProperties agentProperties = new AgentExecutionProperties();
    agentProperties.setMaxParallelJobs(1);
    UUID queueId = UUID.randomUUID();
    when(claimRepository.claimNext(any(), any(), any()))
        .thenReturn(Optional.of(queueId), Optional.empty());
    SlackTaskQueueWorkerService worker =
        new SlackTaskQueueWorkerService(
            claimRepository,
            queueRepository,
            processor,
            executionProperties,
            new SlackTaskQueueProperties(),
            new SlackProperties(),
            agentProperties);

    worker.poll();

    verify(processor, org.mockito.Mockito.timeout(1000)).process(any(), any());
    worker.shutdown();
  }

  @Test
  void doesNotClaimTasksWhenSlackIsDisabled() {
    SlackTaskQueueClaimRepository claimRepository = mock(SlackTaskQueueClaimRepository.class);
    SlackProperties slackProperties = new SlackProperties();
    slackProperties.setEnabled(false);
    SlackTaskQueueWorkerService worker =
        new SlackTaskQueueWorkerService(
            claimRepository,
            mock(SlackTaskQueueRepository.class),
            mock(SlackTaskQueueProcessor.class),
            new AiJobExecutionProperties(),
            new SlackTaskQueueProperties(),
            slackProperties,
            new AgentExecutionProperties());

    worker.poll();

    verify(claimRepository, never()).claimNext(any(), any(), any());
    worker.shutdown();
  }
}
