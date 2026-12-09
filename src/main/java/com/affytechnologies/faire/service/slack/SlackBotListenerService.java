package com.affytechnologies.faire.service.slack;

import com.affytechnologies.faire.config.properties.SlackProperties;
import com.affytechnologies.faire.dataaccess.dto.SlackTaskQueueRequestDto;
import com.slack.api.app_backend.events.payload.EventsApiPayload;
import com.slack.api.bolt.App;
import com.slack.api.bolt.AppConfig;
import com.slack.api.bolt.context.builtin.EventContext;
import com.slack.api.bolt.response.Response;
import com.slack.api.bolt.socket_mode.SocketModeApp;
import com.slack.api.methods.MethodsClient;
import com.slack.api.model.event.AppMentionEvent;
import com.slack.api.model.event.MessageEvent;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
@RequiredArgsConstructor
public class SlackBotListenerService {

  private final SlackProperties properties;
  private final SlackTaskExecutionService slackTaskExecutionService;
  private final SlackClientService slackClientService;
  private SocketModeApp socketModeApp;

  @PostConstruct
  public void start() throws Exception {
    if (!properties.isEnabled()) {
      log.info("Slack bot listener disabled by configuration");
      return;
    }

    if (!properties.isSocketMode()) {
      log.info("Slack Socket Mode listener disabled because slack.mode={}", properties.getMode());
      return;
    }

    if (isBlank(properties.getBotToken()) || isBlank(properties.getAppToken())) {
      log.info("Slack bot listener not started because bot token or app token is missing");
      return;
    }

    AppConfig config =
        AppConfig.builder()
            .slack(slackClientService.slack())
            .singleTeamBotToken(properties.getBotToken())
            .build();
    App app = new App(config);
    app.event(AppMentionEvent.class, this::handleAppMention);
    app.event(MessageEvent.class, this::handleMessageEvent);

    socketModeApp = new SocketModeApp(properties.getAppToken(), app);
    socketModeApp.startAsync();
    log.info(
        "Slack Socket Mode listener started contextMessageLimit={}",
        properties.getContextMessageLimit());
  }

  @PreDestroy
  public void stop() throws Exception {
    if (socketModeApp == null) {
      return;
    }

    log.info("Stopping Slack Socket Mode listener");
    socketModeApp.stop();
  }

  private Response handleAppMention(
      EventsApiPayload<AppMentionEvent> payload, EventContext context) {
    AppMentionEvent event = payload.getEvent();
    String threadTimestamp = threadTimestamp(event);
    String messageTimestamp = messageTimestamp(event);
    String eventKey =
        slackTaskExecutionService.eventKey(event.getChannel(), messageTimestamp, event.getUser());

    log.info(
        "Received Slack app mention channel={} thread={} user={} eventTimestamp={}",
        event.getChannel(),
        threadTimestamp,
        event.getUser(),
        messageTimestamp);

    MethodsClient client = context.client();
    slackTaskExecutionService.enqueueTask(
        new SlackTaskQueueRequestDto(
            eventKey,
            event.getChannel(),
            threadTimestamp,
            threadTimestamp,
            messageTimestamp,
            event.getThreadTs(),
            null,
            event.getUser(),
            event.getUsername(),
            event.getText()),
        client,
        "Please mention me with a software task, for example: `@fAIre update README.md`.");

    return context.ack();
  }

  private Response handleMessageEvent(
      EventsApiPayload<MessageEvent> payload, EventContext context) {
    MessageEvent event = payload.getEvent();
    if (shouldIgnoreMessageEvent(event, context.getBotUserId())) {
      return context.ack();
    }

    String messageTimestamp = messageTimestamp(event);
    String sourceThreadId = threadTimestamp(event.getThreadTs(), messageTimestamp);
    String replyThreadTimestamp = replyThreadTimestamp(event, sourceThreadId);
    boolean multiPersonDirectMessage = isMultiPersonDirectMessage(event);
    String eventKey =
        slackTaskExecutionService.eventKey(event.getChannel(), messageTimestamp, event.getUser());

    log.info(
        "Received Slack message event channelType={} channel={} thread={} user={} eventTimestamp={}",
        event.getChannelType(),
        event.getChannel(),
        sourceThreadId,
        event.getUser(),
        messageTimestamp);

    MethodsClient client = context.client();
    slackTaskExecutionService.enqueueTask(
        new SlackTaskQueueRequestDto(
            eventKey,
            event.getChannel(),
            sourceThreadId,
            replyThreadTimestamp,
            messageTimestamp,
            event.getThreadTs(),
            null,
            event.getUser(),
            null,
            event.getText()),
        client,
        multiPersonDirectMessage
            ? "Please mention me with a software task, for example: `@fAIre update README.md`."
            : "Please send me a software task, for example: `Add a sentence to README.md saying Slack DM smoke test`.");

    return context.ack();
  }

  private String threadTimestamp(AppMentionEvent event) {
    return threadTimestamp(event.getThreadTs(), messageTimestamp(event));
  }

  private String threadTimestamp(String threadTimestamp, String messageTimestamp) {
    return isBlank(threadTimestamp) ? messageTimestamp : threadTimestamp;
  }

  private String replyThreadTimestamp(MessageEvent event, String sourceThreadId) {
    if (isMultiPersonDirectMessage(event)) {
      return sourceThreadId;
    }
    return event.getThreadTs();
  }

  private String messageTimestamp(AppMentionEvent event) {
    return event.getTs();
  }

  private String messageTimestamp(MessageEvent event) {
    return event.getTs();
  }

  private boolean shouldIgnoreMessageEvent(MessageEvent event, String botUserId) {
    if (!isBlank(event.getBotId()) || isBlank(event.getUser()) || isBlank(event.getText())) {
      return true;
    }
    if (isDirectMessage(event)) {
      return false;
    }
    if (isMultiPersonDirectMessage(event)) {
      return !mentionsBot(event.getText(), botUserId);
    }
    return true;
  }

  private boolean isDirectMessage(MessageEvent event) {
    return "im".equalsIgnoreCase(event.getChannelType());
  }

  private boolean isMultiPersonDirectMessage(MessageEvent event) {
    return "mpim".equalsIgnoreCase(event.getChannelType());
  }

  private boolean mentionsBot(String text, String botUserId) {
    if (isBlank(text) || isBlank(botUserId)) {
      return false;
    }
    return text.contains("<@" + botUserId + ">");
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
