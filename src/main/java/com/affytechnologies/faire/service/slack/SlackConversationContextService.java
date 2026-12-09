package com.affytechnologies.faire.service.slack;

import com.affytechnologies.faire.config.properties.SlackProperties;
import com.affytechnologies.faire.dataaccess.dto.ChatMessageDto;
import com.slack.api.methods.MethodsClient;
import com.slack.api.methods.response.conversations.ConversationsHistoryResponse;
import com.slack.api.methods.response.conversations.ConversationsRepliesResponse;
import com.slack.api.model.Message;
import com.slack.api.model.event.AppMentionEvent;
import com.slack.api.model.event.MessageEvent;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class SlackConversationContextService {

  private final SlackProperties properties;
  private final SlackApiRetryService slackApiRetryService;

  public List<ChatMessageDto> loadContext(MethodsClient client, AppMentionEvent event) {
    return loadContext(
        client,
        event.getChannel(),
        threadTimestamp(event),
        messageTimestamp(event),
        event.getUser(),
        event.getUsername(),
        event.getText());
  }

  public List<ChatMessageDto> loadContext(MethodsClient client, MessageEvent event) {
    return loadContext(
        client,
        event.getChannel(),
        threadTimestamp(event),
        messageTimestamp(event),
        event.getUser(),
        null,
        event.getText());
  }

  public List<ChatMessageDto> loadContext(
      MethodsClient client,
      String channel,
      String threadTimestamp,
      String messageTimestamp,
      String user,
      String username,
      String text) {
    return loadContext(
        client, channel, threadTimestamp, messageTimestamp, user, username, text, null);
  }

  public List<ChatMessageDto> loadContext(
      MethodsClient client,
      String channel,
      String threadTimestamp,
      String messageTimestamp,
      String user,
      String username,
      String text,
      String oldestExclusiveTimestamp) {
    try {
      List<Message> messages =
          isBlank(threadTimestamp)
              ? loadChannelHistory(client, channel, messageTimestamp, oldestExclusiveTimestamp)
              : loadThreadReplies(
                  client, channel, threadTimestamp, messageTimestamp, oldestExclusiveTimestamp);
      List<ChatMessageDto> contextMessages = toChatMessages(messages);

      if (!contextMessages.isEmpty()) {
        log.info(
            "Loaded Slack context channel={} thread={} messages={}",
            channel,
            threadTimestamp(threadTimestamp, messageTimestamp),
            contextMessages.size());
        return contextMessages;
      }
    } catch (Exception ex) {
      log.warn(
          "Failed to load Slack context channel={} thread={} error={}",
          channel,
          threadTimestamp(threadTimestamp, messageTimestamp),
          ex.getMessage());
    }

    log.info("Using Slack invocation message as fallback context channel={}", channel);
    return List.of(new ChatMessageDto(author(user, username), text, messageTimestamp));
  }

  private List<Message> loadThreadReplies(
      MethodsClient client,
      String channel,
      String threadTimestamp,
      String messageTimestamp,
      String oldestExclusiveTimestamp)
      throws Exception {
    ConversationsRepliesResponse response =
        slackApiRetryService.executeRead(
            "slack.conversations.replies",
            () ->
                client.conversationsReplies(
                    request -> {
                      request
                          .channel(channel)
                          .ts(threadTimestamp)
                          .inclusive(true)
                          .limit(contextLimit());
                      if (!isBlank(messageTimestamp)) {
                        request.latest(messageTimestamp);
                      }
                      if (!isBlank(oldestExclusiveTimestamp)) {
                        request.oldest(oldestExclusiveTimestamp);
                      }
                      return request;
                    }));
    return filterByTimestamp(response.getMessages(), oldestExclusiveTimestamp, messageTimestamp);
  }

  private List<Message> loadChannelHistory(
      MethodsClient client,
      String channel,
      String messageTimestamp,
      String oldestExclusiveTimestamp)
      throws Exception {
    ConversationsHistoryResponse response =
        slackApiRetryService.executeRead(
            "slack.conversations.history",
            () ->
                client.conversationsHistory(
                    request -> {
                      request
                          .channel(channel)
                          .latest(messageTimestamp)
                          .inclusive(true)
                          .limit(contextLimit());
                      if (!isBlank(oldestExclusiveTimestamp)) {
                        request.oldest(oldestExclusiveTimestamp);
                      }
                      return request;
                    }));
    return filterByTimestamp(response.getMessages(), oldestExclusiveTimestamp, messageTimestamp);
  }

  private List<Message> filterByTimestamp(
      List<Message> messages, String oldestExclusiveTimestamp, String latestInclusiveTimestamp) {
    if (messages == null || messages.isEmpty()) {
      return List.of();
    }
    return messages.stream()
        .filter(message -> isAfter(messageTimestamp(message), oldestExclusiveTimestamp))
        .filter(message -> isAtOrBefore(messageTimestamp(message), latestInclusiveTimestamp))
        .toList();
  }

  private List<ChatMessageDto> toChatMessages(List<Message> messages) {
    if (messages == null || messages.isEmpty()) {
      return List.of();
    }

    return messages.stream()
        .filter(message -> !isBlank(message.getText()))
        .filter(message -> isBlank(message.getBotId()))
        .map(this::toChatMessage)
        .sorted(
            Comparator.comparing(ChatMessageDto::sentAt, Comparator.nullsLast(String::compareTo)))
        .toList();
  }

  private ChatMessageDto toChatMessage(Message message) {
    return new ChatMessageDto(
        author(message.getUser(), message.getUsername()),
        message.getText(),
        messageTimestamp(message));
  }

  private String threadTimestamp(AppMentionEvent event) {
    return event.getThreadTs();
  }

  private String threadTimestamp(MessageEvent event) {
    return event.getThreadTs();
  }

  private String messageTimestamp(AppMentionEvent event) {
    return event.getTs();
  }

  private String messageTimestamp(MessageEvent event) {
    return event.getTs();
  }

  private String messageTimestamp(Message message) {
    return message.getTs();
  }

  private String author(String user, String username) {
    if (!isBlank(user)) {
      return user;
    }
    if (!isBlank(username)) {
      return username;
    }
    return "unknown";
  }

  private String threadTimestamp(String threadTimestamp, String messageTimestamp) {
    return isBlank(threadTimestamp) ? messageTimestamp : threadTimestamp;
  }

  private int contextLimit() {
    return Math.max(1, Math.min(properties.getContextMessageLimit(), 100));
  }

  private boolean isAfter(String timestamp, String oldestExclusiveTimestamp) {
    return isBlank(oldestExclusiveTimestamp)
        || (!isBlank(timestamp) && timestamp.compareTo(oldestExclusiveTimestamp) > 0);
  }

  private boolean isAtOrBefore(String timestamp, String latestInclusiveTimestamp) {
    return isBlank(latestInclusiveTimestamp)
        || (!isBlank(timestamp) && timestamp.compareTo(latestInclusiveTimestamp) <= 0);
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
