package com.affytechnologies.faire.dataaccess.dto;

public record SlackTaskQueueRequestDto(
    String eventKey,
    String channelId,
    String sourceThreadId,
    String replyThreadTimestamp,
    String messageTimestamp,
    String contextThreadTimestamp,
    String oldestContextTimestamp,
    String requestedBy,
    String username,
    String rawText) {}
