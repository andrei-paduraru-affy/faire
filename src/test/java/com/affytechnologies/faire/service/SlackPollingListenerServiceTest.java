package com.affytechnologies.faire.service.slack;

import static org.assertj.core.api.Assertions.assertThat;

import com.affytechnologies.faire.config.properties.SlackProperties;
import com.affytechnologies.faire.service.slack.SlackPollingListenerService;
import com.slack.api.model.Channel;
import com.slack.api.model.MatchedItem;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SlackPollingListenerServiceTest {

  private static final String SLACK_THREAD_TIMESTAMP_FIELD = "thread_ts";

  private final SlackPollingListenerService service =
      new SlackPollingListenerService(new SlackProperties(), null, null, null, null);

  @Test
  void acceptsOwnerMessageWithBotMention() {
    MatchedItem match = match("C123", "UOWNER", "1710000001.000000", "<@BFAIRE> repo:web Fix login");

    assertThat(service.shouldProcess(match, "UOWNER", "BFAIRE", "1710000000.000000")).isTrue();
  }

  @Test
  void rejectsMessageFromDifferentUser() {
    MatchedItem match = match("C123", "UOTHER", "1710000001.000000", "<@BFAIRE> Fix login");

    assertThat(service.shouldProcess(match, "UOWNER", "BFAIRE", "1710000000.000000")).isFalse();
  }

  @Test
  void rejectsMessageWithoutBotMention() {
    MatchedItem match = match("C123", "UOWNER", "1710000001.000000", "faire Fix login");

    assertThat(service.shouldProcess(match, "UOWNER", "BFAIRE", "1710000000.000000")).isFalse();
  }

  @Test
  void rejectsAlreadySeenMessage() {
    MatchedItem match = match("C123", "UOWNER", "1710000001.000000", "<@BFAIRE> Fix login");

    assertThat(service.shouldProcess(match, "UOWNER", "BFAIRE", "1710000001.000000")).isFalse();
  }

  @Test
  void acceptsOwnerMessageFromBotHistoryPolling() {
    SlackPollingListenerService.PolledSlackMessage message =
        polledMessage("C123", "UOWNER", "1710000001.000000", "<@BFAIRE> Fix login", null);

    assertThat(service.shouldProcess(message, "UOWNER", "BFAIRE", "1710000000.000000")).isTrue();
  }

  @Test
  void rejectsDifferentUserMessageFromBotHistoryPolling() {
    SlackPollingListenerService.PolledSlackMessage message =
        polledMessage("C123", "UOTHER", "1710000001.000000", "<@BFAIRE> Fix login", null);

    assertThat(service.shouldProcess(message, "UOWNER", "BFAIRE", "1710000000.000000")).isFalse();
  }

  @Test
  void rejectsBotMessageFromBotHistoryPolling() {
    SlackPollingListenerService.PolledSlackMessage message =
        polledMessage("C123", "UOWNER", "1710000001.000000", "<@BFAIRE> Fix login", "B123");

    assertThat(service.shouldProcess(message, "UOWNER", "BFAIRE", "1710000000.000000")).isFalse();
  }

  @Test
  void extractsThreadTimestampFromPermalink() {
    MatchedItem match = match("C123", "UOWNER", "1710000002.000000", "<@BFAIRE> Fix login");
    match.setPermalink(
        "https://example.slack.com/archives/C123/p1710000002000000?"
            + SLACK_THREAD_TIMESTAMP_FIELD
            + "=1710000001.000000&cid=C123");

    assertThat(service.threadTimestamp(match)).isEqualTo("1710000001.000000");
  }

  @Test
  void extractsThreadTimestampFromDbMessage() {
    MatchedItem match = match("C123", "UOWNER", "1710000002.000000", "<@BFAIRE> Fix login");
    match.setDbMessage(Map.of(SLACK_THREAD_TIMESTAMP_FIELD, "1710000001.000000"));

    assertThat(service.threadTimestamp(match)).isEqualTo("1710000001.000000");
  }

  @Test
  void resolvesExplicitUserToken() {
    SlackProperties properties = new SlackProperties();
    properties.setUserToken(" xoxp-env ");

    SlackPollingListenerService pollingService =
        new SlackPollingListenerService(properties, null, null, null, null);

    assertThat(pollingService.resolveUserToken()).isEqualTo("xoxp-env");
  }

  @Test
  void missingUserTokenReturnsNull() {
    SlackProperties properties = new SlackProperties();

    SlackPollingListenerService pollingService =
        new SlackPollingListenerService(properties, null, null, null, null);

    assertThat(pollingService.resolveUserToken()).isNull();
  }

  private MatchedItem match(String channelId, String userId, String messageTimestamp, String text) {
    Channel channel = new Channel();
    channel.setId(channelId);

    MatchedItem match = new MatchedItem();
    match.setChannel(channel);
    match.setUser(userId);
    match.setTs(messageTimestamp);
    match.setText(text);
    return match;
  }

  private SlackPollingListenerService.PolledSlackMessage polledMessage(
      String channelId, String userId, String messageTimestamp, String text, String botId) {
    return new SlackPollingListenerService.PolledSlackMessage(
        channelId, messageTimestamp, null, userId, null, text, botId);
  }
}
