package com.affytechnologies.faire.service.slack;

import com.affytechnologies.faire.dataaccess.dto.ParsedSlackTask;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class SlackTaskParser {

  private static final Pattern SLACK_MENTION_PATTERN = Pattern.compile("<@[^>]+>");
  private static final Pattern REPOSITORY_HINT_PATTERN =
      Pattern.compile("(?i)(?:^|\\s)(?:repo|repository)\\s*[:=]\\s*([^\\s,;]+)");

  ParsedSlackTask parse(String text) {
    String normalized = normalizeWhitespace(removeBotMentions(text));
    Matcher matcher = REPOSITORY_HINT_PATTERN.matcher(normalized);

    String repositoryHint = null;
    if (matcher.find()) {
      repositoryHint = stripTrailingPunctuation(matcher.group(1));
      normalized =
          normalizeWhitespace(
              normalized.substring(0, matcher.start()) + " " + normalized.substring(matcher.end()));
    }

    return new ParsedSlackTask(blankToNull(repositoryHint), normalized);
  }

  private String removeBotMentions(String text) {
    if (text == null || text.isBlank()) {
      return "";
    }
    return SLACK_MENTION_PATTERN.matcher(text).replaceAll(" ");
  }

  private String normalizeWhitespace(String value) {
    if (value == null || value.isBlank()) {
      return "";
    }
    return value.replaceAll("\\s+", " ").trim();
  }

  private String stripTrailingPunctuation(String value) {
    if (value == null) {
      return null;
    }
    return value.replaceAll("[.,;:]+$", "").trim();
  }

  private String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value;
  }
}
