package com.affytechnologies.faire.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.affytechnologies.faire.dataaccess.dto.AgentTaskRequestDto;
import com.affytechnologies.faire.dataaccess.dto.AiJobDto;
import com.affytechnologies.faire.dataaccess.dto.ChatAgentTaskRequestDto;
import com.affytechnologies.faire.dataaccess.dto.ChatMessageDto;
import com.affytechnologies.faire.dataaccess.dto.ResolvedRepository;
import com.affytechnologies.faire.dataaccess.entity.enums.AiJobStatus;
import java.util.List;
import java.util.UUID;

import com.affytechnologies.faire.service.ai.AgentIntakeService;
import com.affytechnologies.faire.service.ai.AiJobService;
import com.affytechnologies.faire.service.embedding.RepositoryResolverService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AgentIntakeServiceTest {

  @Mock private RepositoryResolverService repositoryResolverService;
  @Mock private AiJobService aiJobService;

  @InjectMocks private AgentIntakeService agentIntakeService;

  @Test
  void normalizesChatRequestBeforeRunningJob() {
    ChatAgentTaskRequestDto request =
        new ChatAgentTaskRequestDto(
            "discord",
            "alex",
            "D-WEB",
            "thread-9",
            "web",
            "develop",
            "Fix login",
            List.of(new ChatMessageDto("maria", "Button overlaps keyboard", "2026-05-06T10:00:00Z")),
            "discord:D-WEB:event-9:alex");

    when(repositoryResolverService.resolve(request))
        .thenReturn(
            new ResolvedRepository(
                "web", "https://gitlab.com/acme/web.git", "101"));
    AiJobDto expected =
        new AiJobDto(
            UUID.randomUUID(),
            null,
            AiJobStatus.MR_CREATED,
            "ai/job-123",
            "develop",
            "https://mr");
    when(aiJobService.run(org.mockito.ArgumentMatchers.any())).thenReturn(expected);

    AiJobDto response = agentIntakeService.run(request);

    ArgumentCaptor<AgentTaskRequestDto> captor = ArgumentCaptor.forClass(AgentTaskRequestDto.class);
    verify(aiJobService).run(captor.capture());
    AgentTaskRequestDto normalized = captor.getValue();

    assertThat(response).isEqualTo(expected);
    assertThat(normalized.source()).isEqualTo("discord");
    assertThat(normalized.sourceChannelId()).isEqualTo("D-WEB");
    assertThat(normalized.sourceThreadId()).isEqualTo("thread-9");
    assertThat(normalized.repositoryName()).isEqualTo("web");
    assertThat(normalized.repositoryUrl()).isEqualTo("https://gitlab.com/acme/web.git");
    assertThat(normalized.repositoryId()).isEqualTo("101");
    assertThat(normalized.targetBranch()).isEqualTo("develop");
    assertThat(normalized.idempotencyKey()).isEqualTo("discord:D-WEB:event-9:alex");
    assertThat(normalized.contextMessages())
        .containsExactly("[2026-05-06T10:00:00Z] maria: Button overlaps keyboard");
  }
}
