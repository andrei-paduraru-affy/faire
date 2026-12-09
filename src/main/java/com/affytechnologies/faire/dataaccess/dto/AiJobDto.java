package com.affytechnologies.faire.dataaccess.dto;

import com.affytechnologies.faire.dataaccess.entity.enums.AiJobStatus;
import com.affytechnologies.faire.dataaccess.entity.enums.GitProvider;
import java.util.UUID;

public record AiJobDto(
    UUID aiJobId,
    GitProvider gitProvider,
    AiJobStatus status,
    String branchName,
    String targetBranch,
    String changeRequestUrl) {}
