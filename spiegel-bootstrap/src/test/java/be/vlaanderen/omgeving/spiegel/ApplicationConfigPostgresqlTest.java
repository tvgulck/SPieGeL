package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository.PostgresqlResourceRepository;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.config.DataSourceProperties;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import be.vlaanderen.omgeving.spiegel.config.TenantProperties;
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
 * Wiring test of the {@code postgresql} data source (feature 046, FR-DS-02, phase 1): when the
 * tenant's default data source has kind {@code postgresql}, the {@code resourceRepository} bean
 * builds the PostgreSQL adapter's repository from the YAML mapping, and it answers resource queries
 * against the database. H2 in-memory in PostgreSQL compatibility mode stands in for a real
 * PostgreSQL.
 */
class ApplicationConfigPostgresqlTest {

  private static final String URL = "jdbc:h2:mem:wiring;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";

  private static TenantProperties tenant() {
    return new TenantProperties(
        URI.create("https://data.example.org"),
        null,
        "store",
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
        null);
  }

  @Test
  void postgresqlDefaultDataSourceYieldsThePostgresqlRepository() throws Exception {
    try (Connection connection = DriverManager.getConnection(URL);
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS countries");
      statement.execute("CREATE TABLE countries (code VARCHAR(10), name VARCHAR(100))");
      statement.execute("INSERT INTO countries (code, name) VALUES ('BE', 'Belgie')");
    }
    DataSourceProperties.PostgresqlMapping mapping =
        new DataSourceProperties.PostgresqlMapping(
            "countries",
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.ColumnMapping(
                    "code", "https://example.org/ns/code", null, null, false),
                new DataSourceProperties.ColumnMapping("name", RDFS_LABEL, null, "nl", false)));
    DataSourceProperties dataSource =
        new DataSourceProperties(
            "postgresql",
            URI.create(URL),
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
            null,
            null,
            null);
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("store", dataSource), Map.of("example", tenant()), List.of(), null, null);

    ResourceRepository repository =
        new ApplicationConfig(properties)
            .resourceRepository(
                (resource, profile) -> List.of(),
                key -> Optional.empty(),
                TestMeterRegistryProviders.providing(null));

    assertThat(repository).isInstanceOf(PostgresqlResourceRepository.class);
    Optional<Graph> description =
        repository.findByResource(
            UserContext.of("test", Set.of()),
            new SpResource("https://example.org", "/id", "BE", "document", Map.of(), null),
            new Profile("default"));
    assertThat(description).isPresent();
    assertThat(description.get().size()).isEqualTo(2);
  }
}
