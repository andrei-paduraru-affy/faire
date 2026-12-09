package com.affytechnologies.faire.dataaccess.dto;

import java.util.List;

public record ChatAgentTaskRequestDto(
    String source,
    String requestedBy,
    String channelId,
    String threadId,
    String repositoryHint,
    String targetBranch,
    String task,
    List<ChatMessageDto> contextMessages,
    String idempotencyKey) {

  public ChatAgentTaskRequestDto(
      String source,
      String requestedBy,
      String channelId,
      String threadId,
      String repositoryHint,
      String targetBranch,
      String task,
      List<ChatMessageDto> contextMessages) {
    this(
        source,
        requestedBy,
        channelId,
        threadId,
        repositoryHint,
        targetBranch,
        task,
        contextMessages,
        null);
  }
}
