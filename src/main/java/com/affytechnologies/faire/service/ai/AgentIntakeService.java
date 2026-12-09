package com.affytechnologies.faire.service.ai;

import com.affytechnologies.faire.dataaccess.dto.AgentTaskRequestDto;
import com.affytechnologies.faire.dataaccess.dto.AiJobDto;
import com.affytechnologies.faire.dataaccess.dto.ChatAgentTaskRequestDto;
import com.affytechnologies.faire.dataaccess.dto.ChatMessageDto;
import com.affytechnologies.faire.dataaccess.dto.ResolvedRepository;
import com.affytechnologies.faire.service.embedding.RepositoryResolverService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class AgentIntakeService {

  private final RepositoryResolverService repositoryResolverService;
  private final AiJobService aiJobService;

  public AiJobDto run(ChatAgentTaskRequestDto request) {
    log.info(
        "Running chat agent task source={} thread={} requestedBy={} targetBranch={} contextMessages={}",
        request.source(),
        request.threadId(),
        request.requestedBy(),
        request.targetBranch(),
        contextMessageCount(request.contextMessages()));
    return aiJobService.run(normalize(request));
  }

  private AgentTaskRequestDto normalize(ChatAgentTaskRequestDto request) {
    ResolvedRepository repository = repositoryResolverService.resolve(request);
    log.info(
        "Normalized chat task source={} thread={} repository={} repositoryId={} targetBranch={}",
        request.source(),
        request.threadId(),
        repository.name(),
        repository.repositoryId(),
        request.targetBranch());
    return new AgentTaskRequestDto(
        request.source(),
        request.channelId(),
        request.threadId(),
        request.requestedBy(),
        repository.name(),
        repository.url(),
        repository.repositoryId(),
        request.targetBranch(),
        request.task(),
        formatContextMessages(request.contextMessages()),
        request.idempotencyKey());
  }

  private List<String> formatContextMessages(List<ChatMessageDto> messages) {
    if (messages == null || messages.isEmpty()) {
      return List.of();
    }
    return messages.stream().map(this::formatContextMessage).toList();
  }

  private String formatContextMessage(ChatMessageDto message) {
    String author = isBlank(message.author()) ? "unknown" : message.author();
    if (isBlank(message.sentAt())) {
      return author + ": " + message.text();
    }
    return "[" + message.sentAt() + "] " + author + ": " + message.text();
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  private int contextMessageCount(List<ChatMessageDto> messages) {
    return messages == null ? 0 : messages.size();
  }
}
