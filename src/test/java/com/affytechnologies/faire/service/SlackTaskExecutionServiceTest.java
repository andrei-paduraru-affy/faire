package com.affytechnologies.faire.service.slack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.affytechnologies.faire.dataaccess.dto.ParsedSlackTask;
import com.affytechnologies.faire.dataaccess.dto.SlackTaskQueueRequestDto;
import com.affytechnologies.faire.dataaccess.entity.SlackTaskQueueItem;
import com.affytechnologies.faire.dataaccess.entity.enums.SlackTaskQueueStatus;
import com.affytechnologies.faire.dataaccess.repository.SlackTaskQueueRepository;
import com.affytechnologies.faire.service.slack.SlackAuthorizationService;
import com.affytechnologies.faire.service.slack.SlackTaskExecutionService;
import com.affytechnologies.faire.service.slack.SlackTaskParser;
import com.slack.api.methods.MethodsClient;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;

class SlackTaskExecutionServiceTest {

  @Test
  void doesNotPersistUnauthorizedTask() {
    SlackTaskParser parser = mock(SlackTaskParser.class);
    SlackAuthorizationService authorizationService = mock(SlackAuthorizationService.class);
    SlackTaskQueueRepository queueRepository = mock(SlackTaskQueueRepository.class);
    MethodsClient client = mock(MethodsClient.class);
    when(authorizationService.isAuthorized("U999", "C999")).thenReturn(false);
    SlackTaskExecutionService service =
        new SlackTaskExecutionService(parser, authorizationService, queueRepository);

    service.enqueueTask(request("event-1", "C999", "U999", "Fix login"), client, "Blank task");

    verifyNoInteractions(parser, queueRepository, client);
  }

  @Test
  void persistsTaskBeforeAnyWorkerExecutesIt() {
    SlackTaskParser parser = mock(SlackTaskParser.class);
    SlackAuthorizationService authorizationService = mock(SlackAuthorizationService.class);
    SlackTaskQueueRepository queueRepository = mock(SlackTaskQueueRepository.class);
    MethodsClient client = mock(MethodsClient.class);
    when(authorizationService.isAuthorized("U123", "C123")).thenReturn(true);
    when(parser.parse("Fix login")).thenReturn(new ParsedSlackTask("web", "Fix login"));
    when(queueRepository.saveAndFlush(any()))
        .thenAnswer(
            invocation -> {
              SlackTaskQueueItem item = invocation.getArgument(0);
              item.setSlackTaskQueueId(UUID.randomUUID());
              return item;
            });
    SlackTaskExecutionService service =
        new SlackTaskExecutionService(parser, authorizationService, queueRepository);

    service.enqueueTask(
        request("slack:C123:1770000000.000000:U123", "C123", "U123", "Fix login"),
        client,
        "Blank task");

    ArgumentCaptor<SlackTaskQueueItem> itemCaptor =
        ArgumentCaptor.forClass(SlackTaskQueueItem.class);
    verify(queueRepository).saveAndFlush(itemCaptor.capture());
    SlackTaskQueueItem item = itemCaptor.getValue();
    assertThat(item.getEventKey()).isEqualTo("slack:C123:1770000000.000000:U123");
    assertThat(item.getRepositoryHint()).isEqualTo("web");
    assertThat(item.getTask()).isEqualTo("Fix login");
    assertThat(item.getStatus()).isEqualTo(SlackTaskQueueStatus.QUEUED);
    assertThat(item.getAvailableAt()).isNotNull();
  }

  @Test
  void blankTaskIsNotAddedToTheQueue() {
    SlackTaskParser parser = mock(SlackTaskParser.class);
    SlackAuthorizationService authorizationService = mock(SlackAuthorizationService.class);
    SlackTaskQueueRepository queueRepository = mock(SlackTaskQueueRepository.class);
    MethodsClient client = mock(MethodsClient.class);
    when(authorizationService.isAuthorized("U123", "C123")).thenReturn(true);
    when(parser.parse(" ")).thenReturn(new ParsedSlackTask(null, ""));
    SlackTaskExecutionService service =
        new SlackTaskExecutionService(parser, authorizationService, queueRepository);

    service.enqueueTask(request("event-1", "C123", "U123", " "), client, "Blank task");

    verify(queueRepository, never()).saveAndFlush(any());
  }

  @Test
  void resolvesDuplicateDeliveryToExistingDurableQueueItem() {
    SlackTaskParser parser = mock(SlackTaskParser.class);
    SlackAuthorizationService authorizationService = mock(SlackAuthorizationService.class);
    SlackTaskQueueRepository queueRepository = mock(SlackTaskQueueRepository.class);
    MethodsClient client = mock(MethodsClient.class);
    SlackTaskQueueItem existing =
        SlackTaskQueueItem.builder()
            .slackTaskQueueId(UUID.randomUUID())
            .eventKey("event-1")
            .status(SlackTaskQueueStatus.PROCESSING)
            .build();
    when(authorizationService.isAuthorized("U123", "C123")).thenReturn(true);
    when(parser.parse("Fix login")).thenReturn(new ParsedSlackTask("web", "Fix login"));
    when(queueRepository.saveAndFlush(any()))
        .thenThrow(new DataIntegrityViolationException("duplicate event"));
    when(queueRepository.findByEventKey("event-1")).thenReturn(Optional.of(existing));
    SlackTaskExecutionService service =
        new SlackTaskExecutionService(parser, authorizationService, queueRepository);

    service.enqueueTask(request("event-1", "C123", "U123", "Fix login"), client, "Blank task");

    verify(queueRepository).findByEventKey("event-1");
    verifyNoInteractions(client);
  }

  private SlackTaskQueueRequestDto request(
      String eventKey, String channel, String user, String text) {
    return new SlackTaskQueueRequestDto(
        eventKey,
        channel,
        "thread-1",
        "thread-1",
        "1770000000.000000",
        "thread-1",
        null,
        user,
        null,
        text);
  }
}
