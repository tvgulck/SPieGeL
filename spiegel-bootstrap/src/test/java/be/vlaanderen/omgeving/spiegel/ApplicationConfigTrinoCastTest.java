package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository.TrinoResourceRepository;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.config.ConfigurationValidator;
import be.vlaanderen.omgeving.spiegel.config.DataSourceProperties;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.net.URI;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.commons.rdf.api.Graph;
import org.junit.jupiter.api.Test;

/**
 * Wiring tests of the Trino id-column casts (feature 076, ADR 0104), added at central integration:
 * the YAML mapping reaches the adapter, and the validator refuses an incomplete cast.
 */
class ApplicationConfigTrinoCastTest {

  private static final String URL = "jdbc:h2:mem:trinocast;DB_CLOSE_DELAY=-1";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";

  @Test
  void numericIdColumnWithDeclaredCastAnswersThroughTheYamlMapping() throws Exception {
    try (Connection connection = DriverManager.getConnection(URL);
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS countries");
      statement.execute("CREATE TABLE countries (code BIGINT, name VARCHAR(100))");
      statement.execute("INSERT INTO countries (code, name) VALUES (42, 'Belgie')");
    }
    ResourceRepository repository =
        ApplicationConfig.repositoryOf(
            dataSource(new DataSourceProperties.IdColumnCastProperties("code", "bigint")),
            (resource, profile) -> List.of(),
            key -> Optional.empty(),
            null);

    assertThat(repository).isInstanceOf(TrinoResourceRepository.class);
    Optional<Graph> description =
        repository.findByResource(
            UserContext.of("test", Set.of()),
            new SpResource("https://example.org", "/id", "42", "document", Map.of(), null),
            new Profile("default"));
    assertThat(description).isPresent();
    assertThat(description.get().size()).isEqualTo(2);
  }

  @Test
  void castWithoutTypeIsRefusedByTheValidator() {
    assertThat(validate(dataSource(new DataSourceProperties.IdColumnCastProperties("code", " "))))
        .anyMatch(v -> v.contains("id-column cast") && v.contains("has no type"));
  }

  @Test
  void castWithoutColumnIsRefusedByTheValidator() {
    assertThat(validate(dataSource(new DataSourceProperties.IdColumnCastProperties(" ", "bigint"))))
        .anyMatch(v -> v.contains("id-column cast") && v.contains("has no column"));
  }

  private static List<String> validate(DataSourceProperties dataSource) {
    return ConfigurationValidator.validate(
        new SpiegelProperties(Map.of("store", dataSource), Map.of(), List.of(), null, null));
  }

  private static DataSourceProperties dataSource(DataSourceProperties.IdColumnCastProperties cast) {
    DataSourceProperties.TrinoMapping mapping =
        new DataSourceProperties.TrinoMapping(
            "countries",
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.ColumnMapping(
                    "code", "https://example.org/ns/code", null, null, false),
                new DataSourceProperties.ColumnMapping("name", RDFS_LABEL, null, "nl", false)),
            List.of(cast));
    return new DataSourceProperties(
        "trino",
        URI.create(URL),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        mapping,
        null,
        null,
        null,
        null,
        null);
  }
}
