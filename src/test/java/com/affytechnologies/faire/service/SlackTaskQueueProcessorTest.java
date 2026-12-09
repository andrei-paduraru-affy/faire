package com.affytechnologies.faire.service.slack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.affytechnologies.faire.config.properties.SlackTaskQueueProperties;
import com.affytechnologies.faire.dataaccess.dto.AiJobDto;
import com.affytechnologies.faire.dataaccess.dto.ChatAgentTaskRequestDto;
import com.affytechnologies.faire.dataaccess.entity.SlackTaskQueueItem;
import com.affytechnologies.faire.dataaccess.entity.enums.AiJobStatus;
import com.affytechnologies.faire.dataaccess.entity.enums.GitProvider;
import com.affytechnologies.faire.dataaccess.entity.enums.SlackTaskQueueStatus;
import com.affytechnologies.faire.dataaccess.repository.SlackTaskQueueRepository;
import com.affytechnologies.faire.service.slack.SlackClientService;
import com.affytechnologies.faire.service.slack.SlackConversationContextService;
import com.affytechnologies.faire.service.slack.SlackTaskQueueLeaseService;
import com.affytechnologies.faire.service.slack.SlackTaskQueueLeaseService.QueueLeaseHeartbeat;
import com.affytechnologies.faire.service.ai.AgentIntakeService;
import com.affytechnologies.faire.service.slack.SlackTaskQueueProcessor;
import com.slack.api.RequestConfigurator;
import com.slack.api.methods.MethodsClient;
import com.slack.api.methods.request.chat.ChatPostMessageRequest;
import com.slack.api.methods.response.chat.ChatPostMessageResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class SlackTaskQueueProcessorTest {

  @Test
  void executesClaimedTaskAndPersistsSuccessfulNotification() throws Exception {
    SlackTaskQueueRepository queueRepository = mock(SlackTaskQueueRepository.class);
    SlackConversationContextService contextService = mock(SlackConversationContextService.class);
    AgentIntakeService intakeService = mock(AgentIntakeService.class);
    SlackTaskQueueLeaseService leaseService = mock(SlackTaskQueueLeaseService.class);
    SlackClientService slackClientService = mock(SlackClientService.class);
    MethodsClient readClient = mock(MethodsClient.class);
    MethodsClient postClient = mock(MethodsClient.class);
    QueueLeaseHeartbeat heartbeat = mock(QueueLeaseHeartbeat.class);
    ChatPostMessageResponse postResponse = mock(ChatPostMessageResponse.class);
    SlackTaskQueueItem item = queueItem();
    UUID jobId = UUID.randomUUID();

    when(queueRepository.findById(item.getSlackTaskQueueId())).thenReturn(Optional.of(item));
    when(leaseService.startHeartbeat(item.getSlackTaskQueueId(), "worker:run"))
        .thenReturn(heartbeat);
    when(heartbeat.renew()).thenReturn(true);
    when(slackClientService.readClient()).thenReturn(readClient);
    when(slackClientService.postClient()).thenReturn(postClient);
    when(contextService.loadContext(any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(List.of());
    when(intakeService.run(any()))
        .thenReturn(
            new AiJobDto(
                jobId,
                GitProvider.GITHUB,
                AiJobStatus.PR_CREATED,
                "ai/job-fix-login",
                "main",
                "https://github.com/acme/web/pull/1"));
    when(postResponse.isOk()).thenReturn(true);
    when(postClient.chatPostMessage(
            org.mockito.ArgumentMatchers
                .<RequestConfigurator<ChatPostMessageRequest.ChatPostMessageRequestBuilder>>any()))
        .thenReturn(postResponse);
    when(queueRepository.complete(
            eq(item.getSlackTaskQueueId()),
            eq(SlackTaskQueueStatus.PROCESSING),
            eq(SlackTaskQueueStatus.COMPLETED),
            eq("worker:run"),
            any()))
        .thenReturn(1);

    SlackTaskQueueProcessor processor =
        new SlackTaskQueueProcessor(
            queueRepository,
            contextService,
            intakeService,
            leaseService,
            new SlackTaskQueueProperties(),
            slackClientService);

    processor.process(item.getSlackTaskQueueId(), "worker:run");

    ArgumentCaptor<ChatAgentTaskRequestDto> requestCaptor =
        ArgumentCaptor.forClass(ChatAgentTaskRequestDto.class);
    verify(intakeService).run(requestCaptor.capture());
    assertThat(requestCaptor.getValue().idempotencyKey()).isEqualTo(item.getEventKey());
    verify(queueRepository).markAcknowledged(eq(item.getSlackTaskQueueId()), any());
    verify(queueRepository)
        .complete(
            eq(item.getSlackTaskQueueId()),
            eq(SlackTaskQueueStatus.PROCESSING),
            eq(SlackTaskQueueStatus.COMPLETED),
            eq("worker:run"),
            any());
    verify(heartbeat).close();
  }

  @Test
  void releasesTaskWhenExistingAiJobIsStillRunning() {
    SlackTaskQueueRepository queueRepository = mock(SlackTaskQueueRepository.class);
    SlackConversationContextService contextService = mock(SlackConversationContextService.class);
    AgentIntakeService intakeService = mock(AgentIntakeService.class);
    SlackTaskQueueLeaseService leaseService = mock(SlackTaskQueueLeaseService.class);
    SlackClientService slackClientService = mock(SlackClientService.class);
    QueueLeaseHeartbeat heartbeat = mock(QueueLeaseHeartbeat.class);
    SlackTaskQueueItem item = queueItem();
    item.setAcknowledgedAt(LocalDateTime.now());

    when(queueRepository.findById(item.getSlackTaskQueueId())).thenReturn(Optional.of(item));
    when(leaseService.startHeartbeat(item.getSlackTaskQueueId(), "worker:run"))
        .thenReturn(heartbeat);
    when(heartbeat.renew()).thenReturn(true);
    when(slackClientService.readClient()).thenReturn(mock(MethodsClient.class));
    when(contextService.loadContext(any(), any(), any(), any(), any(), any(), any(), any()))
        .thenReturn(List.of());
    when(intakeService.run(any()))
        .thenReturn(
            new AiJobDto(
                UUID.randomUUID(),
                GitProvider.GITHUB,
                AiJobStatus.RUNNING,
                "ai/job-fix-login",
                null,
                null));

    SlackTaskQueueProcessor processor =
        new SlackTaskQueueProcessor(
            queueRepository,
            contextService,
            intakeService,
            leaseService,
            new SlackTaskQueueProperties(),
            slackClientService);

    processor.process(item.getSlackTaskQueueId(), "worker:run");

    verify(queueRepository)
        .releaseForRetry(
            eq(item.getSlackTaskQueueId()),
            eq(SlackTaskQueueStatus.PROCESSING),
            eq(SlackTaskQueueStatus.QUEUED),
            eq("worker:run"),
            any(),
            any(),
            any());
  }

  @Test
  void doesNotExecuteTaskAfterQueueOwnershipIsLost() {
    SlackTaskQueueRepository queueRepository = mock(SlackTaskQueueRepository.class);
    SlackConversationContextService contextService = mock(SlackConversationContextService.class);
    AgentIntakeService intakeService = mock(AgentIntakeService.class);
    SlackTaskQueueLeaseService leaseService = mock(SlackTaskQueueLeaseService.class);
    SlackClientService slackClientService = mock(SlackClientService.class);
    QueueLeaseHeartbeat heartbeat = mock(QueueLeaseHeartbeat.class);
    SlackTaskQueueItem item = queueItem();
    when(queueRepository.findById(item.getSlackTaskQueueId())).thenReturn(Optional.of(item));
    when(leaseService.startHeartbeat(item.getSlackTaskQueueId(), "worker:run"))
        .thenReturn(heartbeat);
    when(heartbeat.renew()).thenReturn(false);
    SlackTaskQueueProcessor processor =
        new SlackTaskQueueProcessor(
            queueRepository,
            contextService,
            intakeService,
            leaseService,
            new SlackTaskQueueProperties(),
            slackClientService);

    processor.process(item.getSlackTaskQueueId(), "worker:run");

    verifyNoInteractions(contextService, intakeService, slackClientService);
    verify(queueRepository, never()).complete(any(), any(), any(), any(), any());
    verify(heartbeat).close();
  }

  private SlackTaskQueueItem queueItem() {
    return SlackTaskQueueItem.builder()
        .slackTaskQueueId(UUID.randomUUID())
        .eventKey("slack:C123:1770000000.000000:U123")
        .channelId("C123")
        .sourceThreadId("thread-1")
        .replyThreadTimestamp("thread-1")
        .messageTimestamp("1770000000.000000")
        .contextThreadTimestamp("thread-1")
        .requestedBy("U123")
        .rawText("repo:web Fix login")
        .repositoryHint("web")
        .task("Fix login")
        .status(SlackTaskQueueStatus.PROCESSING)
        .build();
  }
}
