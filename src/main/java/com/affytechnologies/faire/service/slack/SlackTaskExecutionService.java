package com.affytechnologies.faire.service.slack;

import com.affytechnologies.faire.dataaccess.dto.ParsedSlackTask;
import com.affytechnologies.faire.dataaccess.dto.SlackTaskQueueRequestDto;
import com.affytechnologies.faire.dataaccess.entity.SlackTaskQueueItem;
import com.affytechnologies.faire.dataaccess.entity.enums.SlackTaskQueueStatus;
import com.affytechnologies.faire.dataaccess.repository.SlackTaskQueueRepository;
import com.slack.api.methods.MethodsClient;
import com.slack.api.methods.response.chat.ChatPostMessageResponse;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
@Slf4j
@RequiredArgsConstructor
public class SlackTaskExecutionService {

  private static final String SOURCE = "slack";

  private final SlackTaskParser slackTaskParser;
  private final SlackAuthorizationService slackAuthorizationService;
  private final SlackTaskQueueRepository queueRepository;

  public void enqueueTask(
      SlackTaskQueueRequestDto request, MethodsClient postClient, String blankTaskMessage) {
    if (!slackAuthorizationService.isAuthorized(request.requestedBy(), request.channelId())) {
      log.warn(
          "Ignoring unauthorized Slack task channel={} thread={} user={}",
          request.channelId(),
          request.sourceThreadId(),
          request.requestedBy());
      return;
    }

    ParsedSlackTask parsedTask = slackTaskParser.parse(request.rawText());
    if (parsedTask.task().isBlank()) {
      postMessage(
          postClient, request.channelId(), request.replyThreadTimestamp(), blankTaskMessage);
      return;
    }

    LocalDateTime now = now();
    SlackTaskQueueItem queueItem =
        SlackTaskQueueItem.builder()
            .eventKey(request.eventKey())
            .channelId(request.channelId())
            .sourceThreadId(request.sourceThreadId())
            .replyThreadTimestamp(request.replyThreadTimestamp())
            .messageTimestamp(request.messageTimestamp())
            .contextThreadTimestamp(request.contextThreadTimestamp())
            .oldestContextTimestamp(request.oldestContextTimestamp())
            .requestedBy(request.requestedBy())
            .username(request.username())
            .rawText(request.rawText())
            .repositoryHint(parsedTask.repositoryHint())
            .task(parsedTask.task())
            .status(SlackTaskQueueStatus.QUEUED)
            .attemptCount(0)
            .availableAt(now)
            .createdAt(now)
            .updatedAt(now)
            .build();

    boolean created = true;
    try {
      queueItem = queueRepository.saveAndFlush(queueItem);
    } catch (DataIntegrityViolationException ex) {
      created = false;
      queueItem = queueRepository.findByEventKey(request.eventKey()).orElseThrow(() -> ex);
    }

    if (!created) {
      log.info(
          "Ignoring duplicate durable Slack event key={} status={} queueId={}",
          request.eventKey(),
          queueItem.getStatus(),
          queueItem.getSlackTaskQueueId());
    } else {
      log.info(
          "Queued Slack task durably id={} key={} channel={} thread={} user={}",
          queueItem.getSlackTaskQueueId(),
          request.eventKey(),
          request.channelId(),
          request.sourceThreadId(),
          request.requestedBy());
    }
  }

  public String eventKey(String channel, String eventTimestamp, String user) {
    return SOURCE
        + ":"
        + nullToEmpty(channel)
        + ":"
        + nullToEmpty(eventTimestamp)
        + ":"
        + nullToEmpty(user);
  }

  boolean postMessage(
      MethodsClient client, String channel, String threadTimestamp, String text) {
    try {
      ChatPostMessageResponse response =
          client.chatPostMessage(
              slackRequest -> {
                slackRequest.channel(channel).text(text);
                if (!isBlank(threadTimestamp)) {
                  slackRequest.threadTs(threadTimestamp);
                }
                return slackRequest;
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

  private LocalDateTime now() {
    return LocalDateTime.now(ZoneOffset.UTC);
  }

  private String nullToEmpty(String value) {
    return value == null ? "" : value;
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
