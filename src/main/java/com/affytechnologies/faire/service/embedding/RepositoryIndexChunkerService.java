package com.affytechnologies.faire.service.embedding;

import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import com.affytechnologies.faire.config.properties.RepositoryIndexProperties.RepositoryConfig;
import com.affytechnologies.faire.dataaccess.dto.RepositoryIndexChunk;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class RepositoryIndexChunkerService {

  static final String CHUNKER_VERSION = "2";

  private static final List<String> IGNORED_DIRECTORIES =
      List.of(
          ".git",
          ".idea",
          ".vscode",
          "node_modules",
          "target",
          "build",
          "dist",
          ".next",
          "coverage",
          ".gradle",
          ".mvn",
          "vendor");

  private static final Set<String> SOURCE_EXTENSIONS =
      Set.of(
          "java", "kt", "kts", "ts", "tsx", "js", "jsx", "mjs", "cjs", "py", "go", "cs", "php",
          "rb", "rs", "swift", "html", "css", "scss", "sass", "less", "vue", "svelte", "sql",
          "graphql", "gql", "json", "yaml", "yml", "xml");

  private static final Set<String> IGNORED_FILE_NAMES =
      Set.of(
          "package-lock.json",
          "yarn.lock",
          "pnpm-lock.yaml",
          "bun.lockb",
          "gradle.lockfile",
          "pom.xml.versionsBackup");

  private final RepositoryIndexProperties properties;
  private final RepositorySecretScannerService secretScannerService;

  public List<RepositoryIndexChunk> buildChunks(RepositoryConfig repository, Path repoDir)
      throws IOException {
    List<Path> files = listIndexableFiles(repoDir);
    List<Path> metadataFiles = selectMetadataFiles(repoDir, files);
    List<Path> sourceFiles = selectSourceFiles(repoDir, files);
    log.info(
        "Repository index files selected repoKey={} files={} metadataFiles={} sourceFiles={} maxFileBytes={}",
        repository.getKey(),
        files.size(),
        metadataFiles.size(),
        sourceFiles.size(),
        properties.getMaxFileBytes());

    List<RepositoryIndexChunk> chunks = new ArrayList<>();

    chunks.add(buildRepositoryMapChunk(repository, repoDir, files));
    appendFileChunks(repository, repoDir, metadataFiles, chunks);
    appendFileChunks(repository, repoDir, sourceFiles, chunks);

    List<RepositoryIndexChunk> limitedChunks =
        chunks.stream().limit(properties.getMaxChunksPerRepository()).toList();
    log.info(
        "Repository index chunks built repoKey={} chunks={} maxChunkChars={}",
        repository.getKey(),
        limitedChunks.size(),
        properties.getMaxChunkChars());
    return limitedChunks;
  }

  private RepositoryIndexChunk buildRepositoryMapChunk(
      RepositoryConfig repository, Path repoDir, List<Path> files) {
    StringBuilder content = new StringBuilder();
    content.append("Repository: ").append(repository.getName()).append('\n');
    content.append("Key: ").append(repository.getKey()).append('\n');
    if (!isBlank(repository.getDescription())
        && !secretScannerService.containsPotentialSecret(repository.getDescription())) {
      content.append("Description: ").append(repository.getDescription()).append('\n');
    }
    content.append("Files:\n");
    files.stream()
        .map(repoDir::relativize)
        .map(Path::toString)
        .sorted()
        .limit(500)
        .forEach(path -> content.append("- ").append(path).append('\n'));

    return new RepositoryIndexChunk("repository-map", "__repository_map__", content.toString());
  }

  private List<RepositoryIndexChunk> buildFileChunks(
      RepositoryConfig repository, Path repoDir, Path file) throws IOException {
    String relativePath = repoDir.relativize(file).toString();
    String content = Files.readString(file, StandardCharsets.UTF_8);
    if (content.isBlank()) {
      return List.of();
    }
    if (secretScannerService.containsPotentialSecret(content)) {
      log.warn(
          "Repository index skipped file containing potential secret repoKey={} path={}",
          repository.getKey(),
          relativePath);
      return List.of();
    }

    String prefix = "Path: " + relativePath + "\n\n";
    List<RepositoryIndexChunk> chunks = new ArrayList<>();
    int maxContentChars = Math.max(1_000, properties.getMaxChunkChars() - prefix.length());
    for (int start = 0; start < content.length(); start += maxContentChars) {
      int end = Math.min(content.length(), start + maxContentChars);
      String chunkContent = prefix + content.substring(start, end);
      String sourcePath = relativePath;
      if (content.length() > maxContentChars) {
        sourcePath = relativePath + "#chunk-" + (chunks.size() + 1);
      }
      chunks.add(new RepositoryIndexChunk("file", sourcePath, chunkContent));
    }
    return chunks;
  }

  private void appendFileChunks(
      RepositoryConfig repository,
      Path repoDir,
      List<Path> files,
      List<RepositoryIndexChunk> chunks)
      throws IOException {
    for (Path file : files) {
      if (chunks.size() >= properties.getMaxChunksPerRepository()) {
        log.info(
            "Repository index chunk limit reached repoKey={} maxChunks={}",
            repository.getKey(),
            properties.getMaxChunksPerRepository());
        break;
      }
      chunks.addAll(buildFileChunks(repository, repoDir, file));
    }
  }

  private List<Path> selectMetadataFiles(Path repoDir, List<Path> files) {
    return files.stream().filter(file -> isMetadataFile(repoDir.relativize(file).toString())).toList();
  }

  private List<Path> selectSourceFiles(Path repoDir, List<Path> files) {
    return files.stream()
        .filter(file -> isSourceFile(repoDir.relativize(file).toString()))
        .limit(properties.getMaxSourceFilesPerRepository())
        .toList();
  }

  private List<Path> listIndexableFiles(Path repoDir) throws IOException {
    try (var paths = Files.walk(repoDir)) {
      return paths
          .filter(Files::isRegularFile)
          .filter(path -> !Files.isSymbolicLink(path))
          .filter(path -> !isIgnoredPath(repoDir.relativize(path)))
          .filter(path -> !isIgnoredFile(repoDir.relativize(path).toString()))
          .filter(path -> isAllowedPath(repoDir.relativize(path)))
          .filter(this::isSmallEnough)
          .sorted(Comparator.comparing(path -> repoDir.relativize(path).toString()))
          .toList();
    }
  }

  private boolean isIgnoredPath(Path relativePath) {
    for (Path part : relativePath) {
      if (IGNORED_DIRECTORIES.contains(part.toString())) {
        return true;
      }
    }
    return false;
  }

  private boolean isAllowedPath(Path relativePath) {
    String normalizedPath = relativePath.toString().replace('\\', '/').toLowerCase();
    boolean allowed =
        properties.getFileAllowlist().stream()
            .filter(pattern -> pattern != null && !pattern.isBlank())
            .map(this::pathMatcher)
            .anyMatch(matcher -> matcher.matches(Path.of(normalizedPath)));
    if (!allowed) {
      return false;
    }
    return properties.getFileDenylist().stream()
        .filter(pattern -> pattern != null && !pattern.isBlank())
        .map(this::pathMatcher)
        .noneMatch(matcher -> matcher.matches(Path.of(normalizedPath)));
  }

  private PathMatcher pathMatcher(String pattern) {
    String normalizedPattern = pattern.trim().replace('\\', '/').toLowerCase();
    PathMatcher matcher = FileSystems.getDefault().getPathMatcher("glob:" + normalizedPattern);
    if (!normalizedPattern.startsWith("**/")) {
      return matcher;
    }
    PathMatcher rootMatcher =
        FileSystems.getDefault().getPathMatcher("glob:" + normalizedPattern.substring(3));
    return path -> matcher.matches(path) || rootMatcher.matches(path);
  }

  private boolean isSmallEnough(Path path) {
    try {
      return Files.size(path) <= properties.getMaxFileBytes();
    } catch (IOException ex) {
      log.debug("Unable to read file size for repository index path={}", path, ex);
      return false;
    }
  }

  private boolean isMetadataFile(String relativePath) {
    String path = relativePath.replace('\\', '/');
    String fileName = Path.of(path).getFileName().toString().toLowerCase();

    return fileName.startsWith("readme")
        || fileName.equals("package.json")
        || fileName.equals("pom.xml")
        || fileName.startsWith("build.gradle")
        || fileName.startsWith("settings.gradle")
        || fileName.equals("tsconfig.json")
        || fileName.startsWith("next.config")
        || fileName.equals("dockerfile")
        || path.startsWith("docs/");
  }

  private boolean isSourceFile(String relativePath) {
    String path = relativePath.replace('\\', '/');
    String fileName = Path.of(path).getFileName().toString().toLowerCase();
    if (isMetadataFile(path) || isIgnoredFile(path)) {
      return false;
    }
    String extension = extension(fileName);
    if (!SOURCE_EXTENSIONS.contains(extension)) {
      return false;
    }
    return true;
  }

  private boolean isIgnoredFile(String relativePath) {
    String fileName =
        Path.of(relativePath.replace('\\', '/')).getFileName().toString().toLowerCase();
    return IGNORED_FILE_NAMES.contains(fileName)
        || fileName.endsWith(".min.js")
        || fileName.endsWith(".map")
        || fileName.endsWith(".snap")
        || fileName.endsWith(".generated.ts")
        || fileName.endsWith(".generated.js")
        || fileName.endsWith(".generated.java");
  }

  private String extension(String fileName) {
    int lastDot = fileName.lastIndexOf('.');
    if (lastDot < 0 || lastDot == fileName.length() - 1) {
      return "";
    }
    return fileName.substring(lastDot + 1);
  }

  private boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
