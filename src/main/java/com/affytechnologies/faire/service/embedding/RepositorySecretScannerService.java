package com.affytechnologies.faire.service.embedding;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class RepositorySecretScannerService {

  static final String SCANNER_VERSION = "1";

  private static final List<Pattern> KNOWN_SECRET_PATTERNS =
      List.of(
          Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----"),
          Pattern.compile("(?i)\\bgithub_pat_[a-z0-9_]{20,}\\b"),
          Pattern.compile("(?i)\\bgh[opusr]_[a-z0-9]{20,}\\b"),
          Pattern.compile("(?i)\\bglpat-[a-z0-9_-]{20,}\\b"),
          Pattern.compile("(?i)\\bxox[baprs]-[a-z0-9-]{10,}\\b"),
          Pattern.compile("\\bAKIA[0-9A-Z]{16}\\b"),
          Pattern.compile("(?i)\\bsk-[a-z0-9_-]{20,}\\b"));

  private static final Pattern QUOTED_SENSITIVE_ASSIGNMENT =
      Pattern.compile(
          "(?i)\\b(?:api[_-]?key|access[_-]?token|auth[_-]?token|client[_-]?secret|password|passwd)\\b\\s*[:=]\\s*(['\"])([^'\"\\r\\n]{8,})\\1");
  private static final Pattern UNQUOTED_SENSITIVE_ASSIGNMENT =
      Pattern.compile(
          "(?im)\\b(?:api[_-]?key|access[_-]?token|auth[_-]?token|client[_-]?secret|password|passwd)\\b\\s*[:=]\\s*([^\\s#,;]{12,})");

  public boolean containsPotentialSecret(String content) {
    if (content == null || content.isBlank()) {
      return false;
    }
    if (KNOWN_SECRET_PATTERNS.stream().anyMatch(pattern -> pattern.matcher(content).find())) {
      return true;
    }
    return containsSensitiveAssignment(content, QUOTED_SENSITIVE_ASSIGNMENT)
        || containsSensitiveAssignment(content, UNQUOTED_SENSITIVE_ASSIGNMENT);
  }

  private boolean containsSensitiveAssignment(String content, Pattern pattern) {
    Matcher matcher = pattern.matcher(content);
    while (matcher.find()) {
      String candidate = matcher.group(matcher.groupCount());
      if (isLikelyRealValue(candidate)) {
        return true;
      }
    }
    return false;
  }

  private boolean isLikelyRealValue(String candidate) {
    if (candidate == null || candidate.isBlank()) {
      return false;
    }
    String normalized = candidate.trim().toLowerCase(Locale.ROOT);
    return !normalized.contains("${")
        && !normalized.contains("#{")
        && !normalized.contains("getenv")
        && !normalized.contains("process.env")
        && !normalized.contains("properties.")
        && !normalized.contains("config.")
        && !normalized.contains("(")
        && !normalized.contains(")")
        && !normalized.contains("placeholder")
        && !normalized.contains("replace-me")
        && !normalized.contains("replace_with")
        && !normalized.contains("changeme")
        && !normalized.contains("example")
        && !normalized.contains("dummy")
        && !normalized.contains("<empty>")
        && !normalized.equals("null");
  }
}
