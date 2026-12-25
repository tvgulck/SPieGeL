package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository.SparqlEndpointRepository;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.config.ConfigurationValidator;
import be.vlaanderen.omgeving.spiegel.config.DataSourceProperties;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import be.vlaanderen.omgeving.spiegel.config.TenantProperties;
import be.vlaanderen.omgeving.spiegel.health.DataSourceHealthIndicator;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

/**
 * Wiring test of an Ontop source (feature 088, ADR 0116, decision 1): an Ontop endpoint is declared
 * as an ordinary {@code kind: sparql} data source, so every existing kind switch treats it
 * unchanged — the {@link ConfigurationValidator} accepts it, {@link ApplicationConfig#repositoryOf}
 * builds the SPARQL endpoint repository through the fall-through, and the {@link
 * DataSourceHealthIndicator} probes its URL with the SPARQL {@code ASK}. There is no kind {@code
 * ontop} and no new module. The behaviour against a real Ontop service is verified by the opt-in
 * {@code OntopContainerTest} in the {@code ontop} test package.
 */
class ApplicationConfigOntopTest {

  /** An Ontop source exactly as an operator declares it: kind sparql, the endpoint as URL. */
  private static final DataSourceProperties ONTOP_SOURCE =
      new DataSourceProperties(
          "sparql",
          URI.create("http://localhost:8080/sparql"),
          "ontop-public",
          Duration.ofSeconds(20),
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null);

  @Test
  void anOntopEndpointPassesTheValidatorAsAnOrdinarySparqlSource() {
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("ontop", ONTOP_SOURCE), Map.of("example", tenant()), List.of(), null, null);

    assertThat(ConfigurationValidator.validate(properties)).isEmpty();
  }

  @Test
  void repositoryOfFallsThroughToTheSparqlEndpointRepository() {
    ResourceRepository repository =
        ApplicationConfig.repositoryOf(
            ONTOP_SOURCE, (resource, profile) -> List.of(), key -> Optional.empty(), null);

    assertThat(repository).isInstanceOf(SparqlEndpointRepository.class);
  }

  @Test
  void theHealthIndicatorProbesTheOntopUrlAsASparqlEndpoint() {
    // An unreachable Ontop URL makes the source DOWN with the source named: the indicator treats
    // the source as a SPARQL endpoint and sends its ASK probe at the Ontop URL. The behaviour
    // against a live Ontop service (UP, and DOWN when the database behind it is down) is pinned by
    // the opt-in OntopContainerTest.
    DataSourceProperties unreachable =
        new DataSourceProperties(
            "sparql",
            URI.create("http://127.0.0.1:1/sparql"),
            null,
            Duration.ofSeconds(10),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    DataSourceHealthIndicator indicator =
        new DataSourceHealthIndicator(
            new SpiegelProperties(Map.of("ontop", unreachable), Map.of(), List.of(), null, null));

    Health health = indicator.health();

    assertThat(health.getStatus()).isEqualTo(Status.DOWN);
    assertThat(health.getDetails()).containsEntry("ontop", "DOWN");
  }

  /** A minimal tenant whose default data source is the Ontop source, as the YAML would bind it. */
  private static TenantProperties tenant() {
    return new TenantProperties(
        URI.create("https://data.example.org"),
        null,
        "ontop",
        Map.of(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }
}
