package com.affytechnologies.faire.service.slack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.affytechnologies.faire.config.properties.ExternalOperationProperties;
import com.affytechnologies.faire.config.properties.SlackProperties;
import com.affytechnologies.faire.dataaccess.dto.ChatMessageDto;
import com.affytechnologies.faire.service.external.ExternalOperationRetryService;
import com.slack.api.RequestConfigurator;
import com.slack.api.methods.MethodsClient;
import com.slack.api.methods.request.conversations.ConversationsHistoryRequest;
import com.slack.api.methods.request.conversations.ConversationsRepliesRequest;
import com.slack.api.methods.response.conversations.ConversationsHistoryResponse;
import com.slack.api.methods.response.conversations.ConversationsRepliesResponse;
import com.slack.api.model.Message;
import com.slack.api.model.event.AppMentionEvent;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SlackConversationContextServiceTest {

  @Mock private MethodsClient client;

  @Test
  void topLevelInvocationLoadsRecentChannelHistory() throws Exception {
    SlackConversationContextService service = service();
    ConversationsHistoryResponse response = new ConversationsHistoryResponse();
    response.setOk(true);
    response.setMessages(
        List.of(
            message("U111", "previous channel context", "1770000000.000000"),
            message("U123", "create file in affynity", "1770000000.000100")));
    when(client.conversationsHistory(anyHistoryRequest())).thenReturn(response);

    AppMentionEvent event = appMentionEvent(null, "1770000000.000100", "create file in affynity");

    List<ChatMessageDto> context = service.loadContext(client, event);

    assertThat(context)
        .extracting(ChatMessageDto::text)
        .containsExactly("previous channel context", "create file in affynity");
    verify(client).conversationsHistory(anyHistoryRequest());
    verify(client, never()).conversationsReplies(anyRepliesRequest());
  }

  @Test
  void boundedTopLevelInvocationExcludesAlreadyUsedContext() throws Exception {
    SlackConversationContextService service = service();
    ConversationsHistoryResponse response = new ConversationsHistoryResponse();
    response.setOk(true);
    response.setMessages(
        List.of(
            message("U123", "first faire task", "1770000000.000100"),
            message("U111", "new channel context", "1770000000.000200"),
            message("U123", "second faire task", "1770000000.000300"),
            message("U111", "future channel message", "1770000000.000400")));
    when(client.conversationsHistory(anyHistoryRequest()))
        .thenAnswer(
            invocation -> {
              RequestConfigurator<ConversationsHistoryRequest.ConversationsHistoryRequestBuilder>
                  configurator = invocation.getArgument(0);
              ConversationsHistoryRequest request = configuredHistoryRequest(configurator);

              assertThat(request.getOldest()).isEqualTo("1770000000.000100");
              assertThat(request.getLatest()).isEqualTo("1770000000.000300");
              return response;
            });

    List<ChatMessageDto> context =
        service.loadContext(
            client,
            "C123",
            null,
            "1770000000.000300",
            "U123",
            null,
            "second faire task",
            "1770000000.000100");

    assertThat(context)
        .extracting(ChatMessageDto::text)
        .containsExactly("new channel context", "second faire task");
    verify(client).conversationsHistory(anyHistoryRequest());
    verify(client, never()).conversationsReplies(anyRepliesRequest());
  }

  @Test
  void threadedInvocationLoadsOnlyThreadReplies() throws Exception {
    SlackConversationContextService service = service();
    ConversationsRepliesResponse response = new ConversationsRepliesResponse();
    response.setOk(true);
    response.setMessages(
        List.of(
            message("U111", "root context", "1770000000.000000"),
            message("U123", "create file in affynity", "1770000000.000100")));
    when(client.conversationsReplies(anyRepliesRequest())).thenReturn(response);

    AppMentionEvent event =
        appMentionEvent("1770000000.000000", "1770000000.000100", "create file in affynity");

    List<ChatMessageDto> context = service.loadContext(client, event);

    assertThat(context)
        .extracting(ChatMessageDto::text)
        .containsExactly("root context", "create file in affynity");
    verify(client).conversationsReplies(anyRepliesRequest());
    verify(client, never()).conversationsHistory(anyHistoryRequest());
  }

  @Test
  void boundedThreadInvocationExcludesAlreadyUsedReplies() throws Exception {
    SlackConversationContextService service = service();
    ConversationsRepliesResponse response = new ConversationsRepliesResponse();
    response.setOk(true);
    response.setMessages(
        List.of(
            message("U111", "root context", "1770000000.000000"),
            message("U123", "first faire task", "1770000000.000100"),
            message("U111", "new thread reply", "1770000000.000200"),
            message("U123", "second faire task", "1770000000.000300")));
    when(client.conversationsReplies(anyRepliesRequest()))
        .thenAnswer(
            invocation -> {
              RequestConfigurator<ConversationsRepliesRequest.ConversationsRepliesRequestBuilder>
                  configurator = invocation.getArgument(0);
              ConversationsRepliesRequest request = configuredRepliesRequest(configurator);

              assertThat(request.getOldest()).isEqualTo("1770000000.000100");
              assertThat(request.getLatest()).isEqualTo("1770000000.000300");
              assertThat(request.getTs()).isEqualTo("1770000000.000000");
              return response;
            });

    List<ChatMessageDto> context =
        service.loadContext(
            client,
            "C123",
            "1770000000.000000",
            "1770000000.000300",
            "U123",
            null,
            "second faire task",
            "1770000000.000100");

    assertThat(context)
        .extracting(ChatMessageDto::text)
        .containsExactly("new thread reply", "second faire task");
    verify(client).conversationsReplies(anyRepliesRequest());
    verify(client, never()).conversationsHistory(anyHistoryRequest());
  }

  private SlackProperties properties() {
    SlackProperties properties = new SlackProperties();
    properties.setContextMessageLimit(20);
    return properties;
  }

  private SlackConversationContextService service() {
    ExternalOperationRetryService retryService =
        new ExternalOperationRetryService(new ExternalOperationProperties());
    return new SlackConversationContextService(
        properties(), new SlackApiRetryService(retryService));
  }

  private AppMentionEvent appMentionEvent(
      String threadTimestamp, String messageTimestamp, String text) {
    AppMentionEvent event = new AppMentionEvent();
    event.setChannel("C123");
    event.setUser("U123");
    event.setThreadTs(threadTimestamp);
    event.setTs(messageTimestamp);
    event.setText(text);
    return event;
  }

  private Message message(String user, String text, String messageTimestamp) {
    Message message = new Message();
    message.setUser(user);
    message.setText(text);
    message.setTs(messageTimestamp);
    return message;
  }

  private ConversationsHistoryRequest configuredHistoryRequest(
      RequestConfigurator<ConversationsHistoryRequest.ConversationsHistoryRequestBuilder>
          configurator) {
    return configurator.configure(ConversationsHistoryRequest.builder()).build();
  }

  private ConversationsRepliesRequest configuredRepliesRequest(
      RequestConfigurator<ConversationsRepliesRequest.ConversationsRepliesRequestBuilder>
          configurator) {
    return configurator.configure(ConversationsRepliesRequest.builder()).build();
  }

  @SuppressWarnings("unchecked")
  private RequestConfigurator<ConversationsRepliesRequest.ConversationsRepliesRequestBuilder>
      anyRepliesRequest() {
    return any(RequestConfigurator.class);
  }

  @SuppressWarnings("unchecked")
  private RequestConfigurator<ConversationsHistoryRequest.ConversationsHistoryRequestBuilder>
      anyHistoryRequest() {
    return any(RequestConfigurator.class);
  }
}
