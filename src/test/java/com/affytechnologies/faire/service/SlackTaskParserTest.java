package com.affytechnologies.faire.service.slack;

import static org.assertj.core.api.Assertions.assertThat;

import com.affytechnologies.faire.dataaccess.dto.ParsedSlackTask;
import com.affytechnologies.faire.service.slack.SlackTaskParser;
import org.junit.jupiter.api.Test;

class SlackTaskParserTest {

  private final SlackTaskParser parser = new SlackTaskParser();

  @Test
  void removesMentionAndExtractsRepositoryHint() {
    ParsedSlackTask parsed =
        parser.parse("<@U123ABC> repo:web Add a sentence to README.md");

    assertThat(parsed.repositoryHint()).isEqualTo("web");
    assertThat(parsed.task()).isEqualTo("Add a sentence to README.md");
  }

  @Test
  void supportsRepositoryKeywordAndEqualsSeparator() {
    ParsedSlackTask parsed =
        parser.parse("<@U123ABC> repository=affy-technologies-web Fix the homepage header");

    assertThat(parsed.repositoryHint()).isEqualTo("affy-technologies-web");
    assertThat(parsed.task()).isEqualTo("Fix the homepage header");
  }

  @Test
  void keepsTaskWhenRepositoryHintIsMissing() {
    ParsedSlackTask parsed = parser.parse("<@U123ABC> Update the README");

    assertThat(parsed.repositoryHint()).isNull();
    assertThat(parsed.task()).isEqualTo("Update the README");
  }

  @Test
  void returnsBlankTaskWhenOnlyMentionWasProvided() {
    ParsedSlackTask parsed = parser.parse("<@U123ABC>");

    assertThat(parsed.repositoryHint()).isNull();
    assertThat(parsed.task()).isBlank();
  }
}
