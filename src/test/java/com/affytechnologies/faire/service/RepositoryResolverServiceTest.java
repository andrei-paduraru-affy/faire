package com.affytechnologies.faire.service.embedding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.affytechnologies.faire.config.properties.GitProperties;
import com.affytechnologies.faire.config.properties.RepositoryIndexProperties;
import com.affytechnologies.faire.config.properties.RepositoryResolutionProperties;
import com.affytechnologies.faire.dataaccess.dto.ChatAgentTaskRequestDto;
import com.affytechnologies.faire.dataaccess.dto.ChatMessageDto;
import com.affytechnologies.faire.dataaccess.dto.RepositoryRoutingResult;
import com.affytechnologies.faire.dataaccess.dto.ResolvedRepository;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import com.affytechnologies.faire.service.git.GitClient;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RepositoryResolverServiceTest {

  @Mock private RepositoryIndexSearchService repositoryIndexSearchService;
  @Mock private GitClient gitClient;

  @Test
  void resolvesRepositoryFromExplicitHint() {
    ChatAgentTaskRequestDto request = request("web", "Fix login");
    RepositoryResolverService service = service(properties(), gitProperties());
    when(repositoryIndexSearchService.findByHint("web"))
        .thenReturn(Optional.of(routingResult("index-hint", 1.0, 0)));

    ResolvedRepository repository = service.resolve(request);

    assertResolvedRepository(repository);
  }

  @Test
  void resolvesRepositoryFromConfidentIndexMatch() {
    ChatAgentTaskRequestDto request = request(null, "Fix the selected clients panel");
    RepositoryResolverService service = service(properties(), gitProperties());
    RepositoryRoutingResult result = routingResult("index-vector", 0.44, 0.20);
    when(repositoryIndexSearchService.findByHint(null)).thenReturn(Optional.empty());
    when(repositoryIndexSearchService.findBestMatch(request)).thenReturn(Optional.of(result));
    when(repositoryIndexSearchService.isConfident(result)).thenReturn(true);

    ResolvedRepository repository = service.resolve(request);

    assertResolvedRepository(repository);
  }

  @Test
  void resolvesRepositoryFromNaturalLanguageHintInTask() {
    ChatAgentTaskRequestDto request =
        request(null, "Create a file named elica.md saying Elica rules in affynity repo");
    RepositoryResolverService service = service(properties(), gitProperties());
    when(repositoryIndexSearchService.findByHint(null)).thenReturn(Optional.empty());
    when(repositoryIndexSearchService.findByHint("affynity"))
        .thenReturn(Optional.of(routingResult("index-hint", 1.0, 0)));

    ResolvedRepository repository = service.resolve(request);

    assertResolvedRepository(repository);
  }

  @Test
  void resolvesRepositoryFromNaturalLanguageHintInThreadContext() {
    ChatAgentTaskRequestDto request =
        new ChatAgentTaskRequestDto(
            "slack",
            "alex",
            "ANY-CHANNEL",
            "thread-1",
            null,
            null,
            "try again now",
            List.of(new ChatMessageDto("alex", "@fAIre in repo called Affynity", "1")));
    RepositoryResolverService service = service(properties(), gitProperties());
    when(repositoryIndexSearchService.findByHint(null)).thenReturn(Optional.empty());
    when(repositoryIndexSearchService.findByHint("Affynity"))
        .thenReturn(Optional.of(routingResult("index-hint", 1.0, 0)));

    ResolvedRepository repository = service.resolve(request);

    assertResolvedRepository(repository);
  }

  @Test
  void failsWhenIndexMatchIsNotConfident() {
    ChatAgentTaskRequestDto request = request(null, "Fix something");
    RepositoryResolverService service = service(properties(), gitProperties());
    RepositoryRoutingResult result = routingResult("index-vector", 0.21, 0.20);
    when(repositoryIndexSearchService.findByHint(null)).thenReturn(Optional.empty());
    when(repositoryIndexSearchService.findBestMatch(request)).thenReturn(Optional.of(result));
    when(repositoryIndexSearchService.isConfident(result)).thenReturn(false);

    assertThatThrownBy(() -> service.resolve(request))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("Repository match was not confident enough");
  }

  @Test
  void failsWhenRepositoryCannotBeDetermined() {
    ChatAgentTaskRequestDto request = request(null, "Fix something");
    RepositoryResolverService service = service(properties(), gitProperties());
    when(repositoryIndexSearchService.findByHint(null)).thenReturn(Optional.empty());
    when(repositoryIndexSearchService.findBestMatch(request)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.resolve(request))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("Unable to determine repository");
  }

  @Test
  void failsWhenRepositoryHintDoesNotMatchIndexedRepository() {
    ChatAgentTaskRequestDto request = request("unknown-repo", "Fix something");
    RepositoryResolverService service = service(properties(), gitProperties());
    when(repositoryIndexSearchService.findByHint("unknown-repo")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.resolve(request))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("Repository hint did not match an indexed repository");
  }

  @Test
  void fallsBackToDefaultRepositoryWhenConfigured() {
    RepositoryResolutionProperties properties = properties();
    properties.setFallbackToDefaultRepository(true);
    ChatAgentTaskRequestDto request = request(null, "Fix something");
    RepositoryResolverService service = service(properties, gitProperties());
    when(repositoryIndexSearchService.findByHint(null)).thenReturn(Optional.empty());
    when(repositoryIndexSearchService.findBestMatch(request)).thenReturn(Optional.empty());

    ResolvedRepository repository = service.resolve(request);

    assertDefaultRepository(repository);
  }

  @Test
  void resolvesExplicitDefaultRepositoryWhenIndexingIsDisabled() {
    RepositoryIndexProperties indexProperties = new RepositoryIndexProperties();
    indexProperties.setEnabled(false);
    RepositoryResolverService service = service(properties(), gitProperties(), indexProperties);

    ResolvedRepository repository = service.resolve(request("default-web", "Fix login"));

    assertDefaultRepository(repository);
  }

  @Test
  void resolvesRepositoryMentionedNaturallyWhenIndexingIsDisabled() {
    RepositoryIndexProperties indexProperties = new RepositoryIndexProperties();
    indexProperties.setEnabled(false);
    RepositoryResolverService service = service(properties(), gitProperties(), indexProperties);

    ResolvedRepository repository =
        service.resolve(request(null, "Fix login in default-web repo"));

    assertDefaultRepository(repository);
  }

  @Test
  void failsWithoutExplicitRepositoryNameWhenIndexingIsDisabled() {
    RepositoryIndexProperties indexProperties = new RepositoryIndexProperties();
    indexProperties.setEnabled(false);
    RepositoryResolverService service = service(properties(), gitProperties(), indexProperties);

    assertThatThrownBy(() -> service.resolve(request(null, "Fix login")))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("Repository name is required");
  }

  @Test
  void resolvesProviderRepositoryMentionedNaturallyWhenIndexingIsDisabled() {
    RepositoryIndexProperties indexProperties = new RepositoryIndexProperties();
    indexProperties.setEnabled(false);
    RepositoryIndexProperties.RepositoryConfig configuredRepository =
        new RepositoryIndexProperties.RepositoryConfig();
    configuredRepository.setKey("affy-technologies-affynity");
    configuredRepository.setName("affy-technologies/affynity");
    configuredRepository.setUrl("https://github.com/affy-technologies/affynity.git");
    configuredRepository.setRepositoryId("affy-technologies/affynity");
    when(gitClient.resolveRepositories()).thenReturn(List.of(configuredRepository));
    RepositoryResolverService service = service(properties(), gitProperties(), indexProperties);

    ResolvedRepository repository =
        service.resolve(
            request(null, "Now create a new file called test_from_pc.md in affynity repo"));

    assertThat(repository.name()).isEqualTo("affy-technologies/affynity");
    assertThat(repository.url())
        .isEqualTo("https://github.com/affy-technologies/affynity.git");
    assertThat(repository.repositoryId()).isEqualTo("affy-technologies/affynity");
  }

  private RepositoryResolverService service(
      RepositoryResolutionProperties properties, GitProperties gitProperties) {
    return service(properties, gitProperties, new RepositoryIndexProperties());
  }

  private RepositoryResolverService service(
      RepositoryResolutionProperties properties,
      GitProperties gitProperties,
      RepositoryIndexProperties indexProperties) {
    return new RepositoryResolverService(
        properties,
        indexProperties,
        gitProperties,
        repositoryIndexSearchService,
        gitClient);
  }

  private ChatAgentTaskRequestDto request(String repositoryHint, String task) {
    return new ChatAgentTaskRequestDto(
        "slack", "alex", "ANY-CHANNEL", "thread-1", repositoryHint, null, task, List.of());
  }

  private RepositoryRoutingResult routingResult(
      String strategy, double bestScore, double nextBestScore) {
    return new RepositoryRoutingResult(
        new ResolvedRepository("web", "https://gitlab.com/acme/web.git", "101"),
        "acme-web",
        bestScore,
        nextBestScore,
        3,
        strategy);
  }

  private void assertResolvedRepository(ResolvedRepository repository) {
    assertThat(repository.name()).isEqualTo("web");
    assertThat(repository.url()).isEqualTo("https://gitlab.com/acme/web.git");
    assertThat(repository.repositoryId()).isEqualTo("101");
  }

  private void assertDefaultRepository(ResolvedRepository repository) {
    assertThat(repository.name()).isEqualTo("default-web");
    assertThat(repository.url()).isEqualTo("https://gitlab.com/acme/default-web.git");
    assertThat(repository.repositoryId()).isEqualTo("999");
  }

  private RepositoryResolutionProperties properties() {
    RepositoryResolutionProperties properties = new RepositoryResolutionProperties();

    RepositoryResolutionProperties.RepositoryConfig defaultRepository =
        new RepositoryResolutionProperties.RepositoryConfig();
    defaultRepository.setName("default-web");
    defaultRepository.setUrl("https://gitlab.com/acme/default-web.git");
    defaultRepository.setRepositoryId("999");
    properties.setDefaultRepository(defaultRepository);
    return properties;
  }

  private GitProperties gitProperties() {
    GitProperties properties = new GitProperties();
    properties.setRepositoryUrl("https://gitlab.com/acme/default-web.git");
    properties.setRepositoryId("999");
    return properties;
  }
}
