package com.affytechnologies.faire.service.embedding;

import static org.assertj.core.api.Assertions.assertThat;

import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import com.affytechnologies.faire.config.properties.RepositoryIndexProperties.RepositoryConfig;
import com.affytechnologies.faire.dataaccess.dto.RepositoryIndexChunk;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RepositoryIndexChunkerServiceTest {

  @TempDir private Path tempDir;

  @Test
  void buildsRepositoryMapAndImportantFileChunks() throws Exception {
    Files.writeString(tempDir.resolve("README.md"), "# Web\nSelected clients live here.");
    Files.writeString(tempDir.resolve("package.json"), "{\"name\":\"web\"}");
    Files.createDirectories(tempDir.resolve("node_modules"));
    Files.writeString(tempDir.resolve("node_modules/ignored.js"), "ignored");

    RepositoryIndexProperties properties = new RepositoryIndexProperties();
    properties.setMaxChunksPerRepository(10);
    properties.setMaxChunkChars(6_000);
    properties.setMaxFileBytes(200_000);
    properties.setMaxSourceFilesPerRepository(10);

    RepositoryIndexChunkerService service = service(properties);

    List<RepositoryIndexChunk> chunks = service.buildChunks(repository(), tempDir);

    assertThat(chunks).extracting(RepositoryIndexChunk::sourceType).contains("repository-map", "file");
    assertThat(chunks).extracting(RepositoryIndexChunk::sourcePath).contains("README.md", "package.json");
    assertThat(chunks)
        .filteredOn(chunk -> chunk.sourceType().equals("repository-map"))
        .singleElement()
        .satisfies(chunk -> assertThat(chunk.content()).contains("README.md", "package.json"));
    assertThat(chunks).noneMatch(chunk -> chunk.sourcePath().contains("node_modules"));
  }

  @Test
  void buildsSourceFileChunksFromCommonSourceDirectories() throws Exception {
    Files.createDirectories(tempDir.resolve("components"));
    Files.writeString(
        tempDir.resolve("components/SelectedClients.tsx"),
        """
        export function SelectedClients() {
          return <section>Siemens Energy Global Tepsivo Europe</section>;
        }
        """);
    Files.writeString(tempDir.resolve("components/SelectedClients.generated.ts"), "generated");
    Files.writeString(tempDir.resolve("package-lock.json"), "{\"lockfileVersion\": 3}");

    RepositoryIndexProperties properties = new RepositoryIndexProperties();
    properties.setMaxChunksPerRepository(10);
    properties.setMaxChunkChars(6_000);
    properties.setMaxFileBytes(200_000);
    properties.setMaxSourceFilesPerRepository(10);

    RepositoryIndexChunkerService service = service(properties);

    List<RepositoryIndexChunk> chunks = service.buildChunks(repository(), tempDir);

    assertThat(chunks)
        .extracting(RepositoryIndexChunk::sourcePath)
        .contains("components/SelectedClients.tsx")
        .doesNotContain("components/SelectedClients.generated.ts", "package-lock.json");
    assertThat(chunks)
        .filteredOn(chunk -> chunk.sourcePath().equals("components/SelectedClients.tsx"))
        .singleElement()
        .satisfies(chunk -> assertThat(chunk.content()).contains("Siemens Energy", "Tepsivo"));
  }

  @Test
  void limitsSourceFilesPerRepository() throws Exception {
    Files.createDirectories(tempDir.resolve("src"));
    Files.writeString(tempDir.resolve("src/First.ts"), "export const first = 'first';");
    Files.writeString(tempDir.resolve("src/Second.ts"), "export const second = 'second';");

    RepositoryIndexProperties properties = new RepositoryIndexProperties();
    properties.setMaxChunksPerRepository(10);
    properties.setMaxChunkChars(6_000);
    properties.setMaxFileBytes(200_000);
    properties.setMaxSourceFilesPerRepository(1);

    RepositoryIndexChunkerService service = service(properties);

    List<RepositoryIndexChunk> chunks = service.buildChunks(repository(), tempDir);

    assertThat(chunks)
        .extracting(RepositoryIndexChunk::sourcePath)
        .contains("src/First.ts")
        .doesNotContain("src/Second.ts");
  }

  @Test
  void skipsDeniedFilesAndFilesContainingPotentialSecrets() throws Exception {
    Files.createDirectories(tempDir.resolve("src"));
    Files.writeString(tempDir.resolve("src/application.ts"), "export const enabled = true;");
    Files.writeString(
        tempDir.resolve("src/credentials.ts"),
        "export const token = 'github_pat_abcdefghijklmnopqrstuvwxyz123456';");
    Files.writeString(
        tempDir.resolve("src/config.ts"),
        "export const apiKey = 'abcdefghijklmnopqrstuvwxyz123456';");

    RepositoryIndexProperties properties = new RepositoryIndexProperties();
    RepositoryIndexChunkerService service = service(properties);

    List<RepositoryIndexChunk> chunks = service.buildChunks(repository(), tempDir);

    assertThat(chunks)
        .extracting(RepositoryIndexChunk::sourcePath)
        .contains("src/application.ts")
        .doesNotContain("src/credentials.ts", "src/config.ts");
  }

  @Test
  void indexesOnlyFilesMatchingTheConfiguredAllowlist() throws Exception {
    Files.createDirectories(tempDir.resolve("src"));
    Files.createDirectories(tempDir.resolve("components"));
    Files.writeString(tempDir.resolve("src/Allowed.java"), "class Allowed {}");
    Files.writeString(tempDir.resolve("components/Denied.ts"), "export const denied = true;");

    RepositoryIndexProperties properties = new RepositoryIndexProperties();
    properties.setFileAllowlist(List.of("src/**"));
    RepositoryIndexChunkerService service = service(properties);

    List<RepositoryIndexChunk> chunks = service.buildChunks(repository(), tempDir);

    assertThat(chunks)
        .extracting(RepositoryIndexChunk::sourcePath)
        .contains("src/Allowed.java")
        .doesNotContain("components/Denied.ts");
  }

  private RepositoryIndexChunkerService service(RepositoryIndexProperties properties) {
    return new RepositoryIndexChunkerService(properties, new RepositorySecretScannerService());
  }

  private RepositoryConfig repository() {
    RepositoryConfig repository = new RepositoryConfig();
    repository.setKey("web");
    repository.setName("web");
    repository.setUrl("https://gitlab.com/acme/web.git");
    repository.setDescription("Marketing website");
    return repository;
  }
}
