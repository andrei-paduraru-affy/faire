package com.affytechnologies.faire.dataaccess.dto;

import java.util.List;

public record AgentTaskRequestDto(
    String source,
    String sourceChannelId,
    String sourceThreadId,
    String requestedBy,
    String repositoryName,
    String repositoryUrl,
    String repositoryId,
    String targetBranch,
    String task,
    List<String> contextMessages,
    String idempotencyKey) {

  public AgentTaskRequestDto(
      String source,
      String sourceChannelId,
      String sourceThreadId,
      String requestedBy,
      String repositoryName,
      String repositoryUrl,
      String repositoryId,
      String targetBranch,
      String task,
      List<String> contextMessages) {
    this(
        source,
        sourceChannelId,
        sourceThreadId,
        requestedBy,
        repositoryName,
        repositoryUrl,
        repositoryId,
        targetBranch,
        task,
        contextMessages,
        null);
  }
}
