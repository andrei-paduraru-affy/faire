package com.affytechnologies.faire.service.slack;

import com.affytechnologies.faire.config.properties.SlackProperties;
import com.affytechnologies.faire.dataaccess.dto.SlackTaskQueueRequestDto;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import com.slack.api.methods.MethodsClient;
import com.slack.api.methods.response.auth.AuthTestResponse;
import com.slack.api.methods.response.conversations.ConversationsHistoryResponse;
import com.slack.api.methods.response.conversations.ConversationsListResponse;
import com.slack.api.methods.response.search.SearchMessagesResponse;
import com.slack.api.model.Channel;
import com.slack.api.model.Conversation;
import com.slack.api.model.ConversationType;
import com.slack.api.model.MatchedItem;
import com.slack.api.model.Message;
import com.slack.api.model.SearchResult;
import jakarta.annotation.PostConstruct;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
@Slf4j
@RequiredArgsConstructor
public class SlackPollingListenerService {

  private static final String SLACK_THREAD_TIMESTAMP_FIELD = "thread_ts";
  private static final Pattern THREAD_TIMESTAMP_PATTERN =
      Pattern.compile("[?&]" + SLACK_THREAD_TIMESTAMP_FIELD + "=([^&]+)");
  private static final String BLANK_TASK_MESSAGE =
      "Please mention me with a software task, for example: `@fAIre update README.md`.";

  private final SlackProperties properties;
  private final SlackConversationContextStateService slackConversationContextStateService;
  private final SlackTaskExecutionService slackTaskExecutionService;
  private final SlackClientService slackClientService;
  private final SlackApiRetryService slackApiRetryService;
  private final AtomicBoolean polling = new AtomicBoolean(false);
  private final AtomicBoolean initializing = new AtomicBoolean(false);

  private MethodsClient userClient;
  private MethodsClient botClient;
  private MethodsClient readClient;
  private String ownerUserId;
  private String botUserId;
  private String latestSeenTimestamp;
  private boolean ownerUserIdMode;
  private boolean missingTokenLogged;
  private List<String> cachedPollingChannelIds;

  @PostConstruct
  public void start() {
    if (!properties.isEnabled() || !properties.isPollingMode()) {
      return;
    }
    initialize();
  }

  @Scheduled(
      fixedDelayString = "${slack.polling-interval-ms:10000}",
      initialDelayString = "${slack.polling-initial-delay-ms:5000}")
  public void poll() {
    if (!properties.isEnabled() || !properties.isPollingMode()) {
      return;
    }
    if (!isReady()) {
      initialize();
    }
    if (!isReady() || !polling.compareAndSet(false, true)) {
      return;
    }

    try {
      pollMentions();
    } catch (Exception ex) {
      log.warn("Slack polling failed: {}", ex.getMessage());
    } finally {
      polling.set(false);
    }
  }

  private void initialize() {
    if (isReady() || !initializing.compareAndSet(false, true)) {
      return;
    }

    try {
      String userToken = resolveUserToken();
      String configuredOwnerUserId = trimToNull(properties.getOwnerUserId());
      if (isBlank(properties.getBotToken())
          || (isBlank(userToken) && isBlank(configuredOwnerUserId))) {
        if (!missingTokenLogged) {
          log.info(
              "Slack polling listener waiting for SLACK_BOT_TOKEN and either SLACK_USER_TOKEN "
                  + "or SLACK_OWNER_USER_ID. Add them to .env and restart the application.");
          missingTokenLogged = true;
        }
        return;
      }

      botClient = slackClientService.postClient();
      if (!isBlank(userToken)) {
        userClient = slackClientService.readClient();
        readClient = userClient;
        ownerUserId = loadUserId(userClient, userToken, "user");
        ownerUserIdMode = false;
      } else {
        userClient = null;
        readClient = botClient;
        ownerUserId = configuredOwnerUserId;
        ownerUserIdMode = true;
      }
      botUserId = resolveBotUserId();
      latestSeenTimestamp =
          slackTimestamp(
              Instant.now()
                  .minus(Duration.ofSeconds(Math.max(0, properties.getPollingLookbackSeconds()))));
      missingTokenLogged = false;
      log.info(
          "Slack polling listener started ownerUserId={} botUserId={} mode={} pollingIntervalMs={} pollingLookbackSeconds={}",
          ownerUserId,
          botUserId,
          ownerUserIdMode ? "bot-owner-user-id" : "user-token-search",
          properties.getPollingIntervalMs(),
          properties.getPollingLookbackSeconds());
    } catch (Exception ex) {
      userClient = null;
      botClient = null;
      readClient = null;
      ownerUserId = null;
      botUserId = null;
      ownerUserIdMode = false;
      log.warn("Slack polling listener could not start: {}", ex.getMessage());
    } finally {
      initializing.set(false);
    }
  }

  private void pollMentions() throws Exception {
    if (ownerUserIdMode) {
      pollBotOwnerMentions();
    } else {
      pollUserTokenSearchMentions();
    }
  }

  private void pollUserTokenSearchMentions() throws Exception {
    SearchMessagesResponse response =
        slackApiRetryService.executeRead(
            "slack.search.messages",
            () ->
                userClient.searchMessages(
                    request ->
                        request
                            .query("<@" + botUserId + ">")
                            .sort("timestamp")
                            .sortDir("desc")
                            .count(searchCount())
                            .page(1)));

    SearchResult messages = response.getMessages();
    if (messages == null || messages.getMatches() == null || messages.getMatches().isEmpty()) {
      return;
    }

    List<MatchedItem> matches =
        messages.getMatches().stream()
            .filter(match -> shouldProcess(match, ownerUserId, botUserId, latestSeenTimestamp))
            .sorted(
                Comparator.comparing(
                    this::messageTimestamp, Comparator.nullsLast(String::compareTo)))
            .toList();

    if (matches.isEmpty()) {
      return;
    }

    matches.stream().map(this::toPolledMessage).forEach(this::scheduleMessage);
    matches.stream()
        .map(this::messageTimestamp)
        .filter(timestamp -> !isBlank(timestamp))
        .max(String::compareTo)
        .ifPresent(timestamp -> latestSeenTimestamp = timestamp);
  }

  private void pollBotOwnerMentions() throws Exception {
    List<PolledSlackMessage> messages = new ArrayList<>();
    for (String channelId : pollingChannelIds()) {
      messages.addAll(loadChannelMentions(channelId));
    }

    List<PolledSlackMessage> processableMessages =
        messages.stream()
            .filter(message -> shouldProcess(message, ownerUserId, botUserId, latestSeenTimestamp))
            .sorted(
                Comparator.comparing(
                    PolledSlackMessage::messageTimestamp,
                    Comparator.nullsLast(String::compareTo)))
            .toList();

    if (processableMessages.isEmpty()) {
      return;
    }

    processableMessages.forEach(this::scheduleMessage);
    processableMessages.stream()
        .map(PolledSlackMessage::messageTimestamp)
        .filter(timestamp -> !isBlank(timestamp))
        .max(String::compareTo)
        .ifPresent(timestamp -> latestSeenTimestamp = timestamp);
  }

  private List<PolledSlackMessage> loadChannelMentions(String channelId) {
    try {
      ConversationsHistoryResponse response =
          slackApiRetryService.executeRead(
              "slack.conversations.history",
              () ->
                  botClient.conversationsHistory(
                      request ->
                          request
                              .channel(channelId)
                              .oldest(latestSeenTimestamp)
                              .inclusive(false)
                              .limit(searchCount())));
      if (response.getMessages() == null || response.getMessages().isEmpty()) {
        return List.of();
      }

      return response.getMessages().stream()
          .map(message -> toPolledMessage(channelId, message))
          .filter(Objects::nonNull)
          .toList();
    } catch (Exception ex) {
      log.warn("Slack bot-owner polling skipped channel={} error={}", channelId, ex.getMessage());
      return List.of();
    }
  }

  private void scheduleMessage(PolledSlackMessage message) {
    String channel = message.channel();
    String messageTimestamp = message.messageTimestamp();
    String threadTimestamp = message.threadTimestamp();
    String sourceThreadId = isBlank(threadTimestamp) ? messageTimestamp : threadTimestamp;
    String oldestExclusiveContextTimestamp =
        slackConversationContextStateService.findLatestContextTimestamp(channel, threadTimestamp);
    String eventKey =
        slackTaskExecutionService.eventKey(channel, messageTimestamp, message.user());

    log.info(
        "Received Slack polled mention channel={} thread={} user={} eventTimestamp={}",
        channel,
        sourceThreadId,
        message.user(),
        messageTimestamp);

    String contextThreadTimestamp =
        sourceThreadId.equals(messageTimestamp) ? null : sourceThreadId;
    slackTaskExecutionService.enqueueTask(
        new SlackTaskQueueRequestDto(
            eventKey,
            channel,
            sourceThreadId,
            sourceThreadId,
            messageTimestamp,
            contextThreadTimestamp,
            oldestExclusiveContextTimestamp,
            message.user(),
            message.username(),
            message.text()),
        botClient,
        BLANK_TASK_MESSAGE);
    slackConversationContextStateService.recordContextTimestamp(
        channel, threadTimestamp, messageTimestamp);
    if (isBlank(threadTimestamp)) {
      slackConversationContextStateService.recordContextTimestamp(
          channel, messageTimestamp, messageTimestamp);
    }
  }

  boolean shouldProcess(
      MatchedItem match,
      String expectedUserId,
      String expectedBotUserId,
      String latestSeenTimestamp) {
    if (match == null
        || isBlank(match.getText())
        || isBlank(messageTimestamp(match))
        || isBlank(channelId(match))
        || !isBlank(match.getBotId())) {
      return false;
    }
    if (!matches(expectedUserId, match.getUser())) {
      return false;
    }
    if (!mentionsBot(match.getText(), expectedBotUserId)) {
      return false;
    }
    return isBlank(latestSeenTimestamp)
        || messageTimestamp(match).compareTo(latestSeenTimestamp) > 0;
  }

  boolean shouldProcess(
      PolledSlackMessage message,
      String expectedUserId,
      String expectedBotUserId,
      String latestSeenTimestamp) {
    if (message == null
        || isBlank(message.text())
        || isBlank(message.messageTimestamp())
        || isBlank(message.channel())
        || !isBlank(message.botId())) {
      return false;
    }
    if (!matches(expectedUserId, message.user())) {
      return false;
    }
    if (!mentionsBot(message.text(), expectedBotUserId)) {
      return false;
    }
    return isBlank(latestSeenTimestamp)
        || message.messageTimestamp().compareTo(latestSeenTimestamp) > 0;
  }

  String threadTimestamp(MatchedItem match) {
    String dbThreadTimestamp = stringValue(match.getDbMessage(), SLACK_THREAD_TIMESTAMP_FIELD);
    String messageTimestamp = messageTimestamp(match);
    if (!isBlank(dbThreadTimestamp) && !dbThreadTimestamp.equals(messageTimestamp)) {
      return dbThreadTimestamp;
    }

    Matcher matcher = THREAD_TIMESTAMP_PATTERN.matcher(nullToEmpty(match.getPermalink()));
    if (!matcher.find()) {
      return null;
    }

    String decodedThreadTimestamp = URLDecoder.decode(matcher.group(1), StandardCharsets.UTF_8);
    return decodedThreadTimestamp.equals(messageTimestamp) ? null : decodedThreadTimestamp;
  }

  private String messageTimestamp(MatchedItem match) {
    return match == null ? null : match.getTs();
  }

  private String channelId(MatchedItem match) {
    if (match == null) {
      return null;
    }
    Channel channel = match.getChannel();
    if (channel != null && !isBlank(channel.getId())) {
      return channel.getId();
    }
    return stringValue(match.getDbMessage(), "channel");
  }

  private String resolveBotUserId() throws Exception {
    if (!isBlank(properties.getBotUserId())) {
      return properties.getBotUserId().trim();
    }
    return loadUserId(botClient, properties.getBotToken(), "bot");
  }

  String resolveUserToken() {
    if (!isBlank(properties.getUserToken())) {
      return properties.getUserToken().trim();
    }
    return null;
  }

  private List<String> pollingChannelIds() throws Exception {
    if (cachedPollingChannelIds != null) {
      return cachedPollingChannelIds;
    }

    List<String> configuredChannelIds = splitCsv(properties.getPollingChannelIds());
    if (!configuredChannelIds.isEmpty()) {
      cachedPollingChannelIds = configuredChannelIds;
      return cachedPollingChannelIds;
    }

    ConversationsListResponse response =
        slackApiRetryService.executeRead(
            "slack.conversations.list",
            () ->
                botClient.conversationsList(
                    request ->
                        request
                            .types(pollingConversationTypes())
                            .excludeArchived(true)
                            .limit(200)));

    cachedPollingChannelIds =
        nullToEmpty(response.getChannels()).stream()
            .filter(Conversation::isMember)
            .map(Conversation::getId)
            .filter(channelId -> !isBlank(channelId))
            .distinct()
            .toList();
    log.info("Loaded Slack polling channels count={}", cachedPollingChannelIds.size());
    return cachedPollingChannelIds;
  }

  private String loadUserId(MethodsClient client, String token, String tokenType) throws Exception {
    AuthTestResponse response =
        slackApiRetryService.executeRead(
            "slack.auth.test", () -> client.authTest(request -> request.token(token)));
    String userId = isBlank(response.getUserId()) ? response.getUser() : response.getUserId();
    if (isBlank(userId)) {
      throw new BusinessException(
          HttpStatus.BAD_GATEWAY, tokenType + " auth.test did not return a user id");
    }
    return userId;
  }

  private boolean isReady() {
    return properties.isEnabled()
        && properties.isPollingMode()
        && readClient != null
        && botClient != null
        && !isBlank(ownerUserId)
        && !isBlank(botUserId);
  }

  private int searchCount() {
    return Math.max(1, Math.min(properties.getPollingSearchCount(), 100));
  }

  private String slackTimestamp(Instant instant) {
    return instant.getEpochSecond() + ".000000";
  }

  private PolledSlackMessage toPolledMessage(MatchedItem match) {
    if (match == null) {
      return null;
    }
    return new PolledSlackMessage(
        channelId(match),
        messageTimestamp(match),
        threadTimestamp(match),
        match.getUser(),
        match.getUsername(),
        match.getText(),
        match.getBotId());
  }

  private PolledSlackMessage toPolledMessage(String channelId, Message message) {
    if (message == null) {
      return null;
    }
    return new PolledSlackMessage(
        channelId,
        message.getTs(),
        normalizeThreadTimestamp(message.getThreadTs(), message.getTs()),
        message.getUser(),
        message.getUsername(),
        message.getText(),
        message.getBotId());
  }

  private String normalizeThreadTimestamp(String threadTimestamp, String messageTimestamp) {
    if (isBlank(threadTimestamp) || threadTimestamp.equals(messageTimestamp)) {
      return null;
    }
    return threadTimestamp;
  }

  private boolean mentionsBot(String text, String botUserId) {
    if (isBlank(text) || isBlank(botUserId)) {
      return false;
    }
    return text.contains("<@" + botUserId + ">");
  }

  private boolean matches(String expected, String actual) {
    return !isBlank(expected)
        && !isBlank(actual)
        && expected.trim().equalsIgnoreCase(actual.trim());
  }

  private String stringValue(Map<String, Object> values, String key) {
    if (values == null || !values.containsKey(key)) {
      return null;
    }
    Object value = values.get(key);
    return value == null ? null : value.toString();
  }

  private String nullToEmpty(String value) {
    return value == null ? "" : value;
  }

  private <T> List<T> nullToEmpty(List<T> values) {
    return values == null ? List.of() : values;
  }

  private List<String> splitCsv(String value) {
    if (isBlank(value)) {
      return List.of();
    }
    return Pattern.compile(",")
        .splitAsStream(value)
        .map(String::trim)
        .filter(part -> !part.isBlank())
        .distinct()
        .toList();
  }

  private List<ConversationType> pollingConversationTypes() {
    List<ConversationType> conversationTypes =
        splitCsv(properties.getPollingConversationTypes()).stream()
            .map(this::toConversationType)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
    return conversationTypes.isEmpty()
        ? List.of(ConversationType.PUBLIC_CHANNEL, ConversationType.PRIVATE_CHANNEL)
        : conversationTypes;
  }

  private ConversationType toConversationType(String value) {
    try {
      return ConversationType.valueOf(value.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException ex) {
      log.warn("Ignoring unknown Slack conversation type: {}", value);
      return null;
    }
  }

  private String trimToNull(String value) {
    if (isBlank(value)) {
      return null;
    }
    return value.trim();
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  record PolledSlackMessage(
      String channel,
      String messageTimestamp,
      String threadTimestamp,
      String user,
      String username,
      String text,
      String botId) {}
}
