package com.affytechnologies.faire.service.slack;

import com.affytechnologies.faire.config.properties.SlackTaskQueueProperties;
import com.affytechnologies.faire.dataaccess.dto.AiJobDto;
import com.affytechnologies.faire.dataaccess.dto.ChatAgentTaskRequestDto;
import com.affytechnologies.faire.dataaccess.dto.ChatMessageDto;
import com.affytechnologies.faire.dataaccess.entity.SlackTaskQueueItem;
import com.affytechnologies.faire.dataaccess.entity.enums.AiJobStatus;
import com.affytechnologies.faire.dataaccess.entity.enums.SlackTaskQueueStatus;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import com.affytechnologies.faire.dataaccess.repository.SlackTaskQueueRepository;
import com.affytechnologies.faire.service.slack.SlackTaskQueueLeaseService.QueueLeaseHeartbeat;
import com.affytechnologies.faire.service.ai.AgentIntakeService;
import com.slack.api.methods.MethodsClient;
import com.slack.api.methods.response.chat.ChatPostMessageResponse;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class SlackTaskQueueProcessor {

  private static final String SOURCE = "slack";
  private static final String REPOSITORY_RESOLUTION_MESSAGE =
      "I could not confidently determine which repository needs changes, so I did not start Codex. "
          + "Please mention the repo name/path or add more context.";
  private static final String RECEIVED_MESSAGE =
      "Received fAIre task. I will create a branch and change request if the repository can be "
          + "determined and changes are generated.";

  private final SlackTaskQueueRepository queueRepository;
  private final SlackConversationContextService contextService;
  private final AgentIntakeService agentIntakeService;
  private final SlackTaskQueueLeaseService leaseService;
  private final SlackTaskQueueProperties queueProperties;
  private final SlackClientService slackClientService;

  public void process(UUID queueId, String leaseOwner) {
    SlackTaskQueueItem item =
        queueRepository
            .findById(queueId)
            .orElseThrow(
                () ->
                    new BusinessException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "Claimed Slack queue item was not found."));
    try (QueueLeaseHeartbeat heartbeat = leaseService.startHeartbeat(queueId, leaseOwner)) {
      if (!heartbeat.renew()) {
        log.warn("Skipping Slack task because queue ownership was lost id={}", queueId);
        return;
      }
      try {
        acknowledge(item);
        List<ChatMessageDto> contextMessages = loadContext(item);
        AiJobDto job =
            agentIntakeService.run(
                new ChatAgentTaskRequestDto(
                    SOURCE,
                    item.getRequestedBy(),
                    item.getChannelId(),
                    item.getSourceThreadId(),
                    item.getRepositoryHint(),
                    null,
                    item.getTask(),
                    contextMessages,
                    item.getEventKey()));
        if (!isTerminal(job.status())) {
          releaseForRetry(item, leaseOwner, "AI job is still owned by another worker.");
          return;
        }
        finishWithNotification(
            item, leaseOwner, heartbeat, buildJobResultMessage(job), false, null);
      } catch (BusinessException ex) {
        log.warn(
            "Queued Slack task repository resolution failed id={} channel={} user={}",
            queueId,
            item.getChannelId(),
            item.getRequestedBy());
        finishWithNotification(
            item,
            leaseOwner,
            heartbeat,
            REPOSITORY_RESOLUTION_MESSAGE,
            true,
            "Repository could not be resolved. Reference: " + queueId);
      } catch (Exception ex) {
        log.error(
            "Queued Slack task failed id={} channel={} user={} errorType={}",
            queueId,
            item.getChannelId(),
            item.getRequestedBy(),
            ex.getClass().getSimpleName());
        finishWithNotification(
            item,
            leaseOwner,
            heartbeat,
            "fAIre job failed before a change request was created. Reference: "
                + item.getEventKey(),
            true,
            "Slack task processing failed. Reference: " + queueId);
      }
    }
  }

  private List<ChatMessageDto> loadContext(SlackTaskQueueItem item) {
    return contextService.loadContext(
        slackClientService.readClient(),
        item.getChannelId(),
        item.getContextThreadTimestamp(),
        item.getMessageTimestamp(),
        item.getRequestedBy(),
        item.getUsername(),
        item.getRawText(),
        item.getOldestContextTimestamp());
  }

  private void finishWithNotification(
      SlackTaskQueueItem item,
      String leaseOwner,
      QueueLeaseHeartbeat heartbeat,
      String message,
      boolean failed,
      String errorMessage) {
    if (!heartbeat.renew()) {
      log.warn(
          "Skipping Slack result because queue ownership was lost id={}",
          item.getSlackTaskQueueId());
      return;
    }
    if (!postMessage(
        slackClientService.postClient(),
        item.getChannelId(),
        item.getReplyThreadTimestamp(),
        message)) {
      releaseForRetry(item, leaseOwner, "Slack result notification could not be delivered.");
      return;
    }

    LocalDateTime now = now();
    try {
      int updated =
          failed
              ? queueRepository.fail(
                  item.getSlackTaskQueueId(),
                  SlackTaskQueueStatus.PROCESSING,
                  SlackTaskQueueStatus.FAILED,
                  leaseOwner,
                  errorMessage,
                  now)
              : queueRepository.complete(
                  item.getSlackTaskQueueId(),
                  SlackTaskQueueStatus.PROCESSING,
                  SlackTaskQueueStatus.COMPLETED,
                  leaseOwner,
                  now);
      if (updated == 0) {
        log.warn(
            "Slack queue result was sent but completion ownership was lost id={}",
            item.getSlackTaskQueueId());
      }
    } catch (RuntimeException ex) {
      log.error(
          "Slack queue result was sent but completion could not be persisted id={} errorType={}",
          item.getSlackTaskQueueId(),
          ex.getClass().getSimpleName());
    }
  }

  private void acknowledge(SlackTaskQueueItem item) {
    if (item.getAcknowledgedAt() != null) {
      return;
    }
    if (postMessage(
        slackClientService.postClient(),
        item.getChannelId(),
        item.getReplyThreadTimestamp(),
        RECEIVED_MESSAGE)) {
      try {
        queueRepository.markAcknowledged(item.getSlackTaskQueueId(), now());
      } catch (RuntimeException ex) {
        log.warn(
            "Slack task acknowledgement was sent but could not be persisted id={} errorType={}",
            item.getSlackTaskQueueId(),
            ex.getClass().getSimpleName());
      }
    }
  }

  private void releaseForRetry(SlackTaskQueueItem item, String leaseOwner, String message) {
    LocalDateTime now = now();
    queueRepository.releaseForRetry(
        item.getSlackTaskQueueId(),
        SlackTaskQueueStatus.PROCESSING,
        SlackTaskQueueStatus.QUEUED,
        leaseOwner,
        now.plus(queueProperties.getRetryDelay()),
        message,
        now);
  }

  boolean postMessage(
      MethodsClient client, String channel, String threadTimestamp, String text) {
    try {
      ChatPostMessageResponse response =
          client.chatPostMessage(
              request -> {
                request.channel(channel).text(text);
                if (!isBlank(threadTimestamp)) {
                  request.threadTs(threadTimestamp);
                }
                return request;
              });
      if (response != null && response.isOk()) {
        return true;
      }
      log.warn(
          "Slack message post failed channel={} thread={} error={}",
          channel,
          threadTimestamp,
          response == null ? "empty_response" : response.getError());
    } catch (Exception ex) {
      log.warn(
          "Failed to post Slack message channel={} thread={} errorType={}",
          channel,
          threadTimestamp,
          ex.getClass().getSimpleName());
    }
    return false;
  }

  String buildJobResultMessage(AiJobDto job) {
    if ((job.status() == AiJobStatus.MR_CREATED || job.status() == AiJobStatus.PR_CREATED)
        && !isBlank(job.changeRequestUrl())) {
      String targetBranch =
          isBlank(job.targetBranch())
              ? "the repository default branch"
              : "`" + job.targetBranch() + "`";
      String requestType =
          job.status() == AiJobStatus.PR_CREATED ? "Pull request" : "Merge request";
      return requestType + " created against " + targetBranch + ": " + job.changeRequestUrl();
    }
    return "fAIre job ended with status " + job.status() + ". Reference: " + job.aiJobId();
  }

  private boolean isTerminal(AiJobStatus status) {
    return status == AiJobStatus.MR_CREATED
        || status == AiJobStatus.PR_CREATED
        || status == AiJobStatus.FAILED
        || status == AiJobStatus.CANCELLED;
  }

  private LocalDateTime now() {
    return LocalDateTime.now(ZoneOffset.UTC);
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
