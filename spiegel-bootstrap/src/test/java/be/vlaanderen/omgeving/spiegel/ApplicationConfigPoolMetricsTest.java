package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository.PostgresqlConnectionPool;
import be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository.TrinoConnectionPool;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.config.DataSourceProperties;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import be.vlaanderen.omgeving.spiegel.config.TenantProperties;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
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
 * Wiring tests of the pool metrics (feature 071, ADR 0099): the {@code resourceRepository} bean
 * passes the actuator's meter registry into the PostgreSQL and Trino pools, so the borrows of the
 * boot-time probe and of the queries show up on {@code spiegel.pool.borrows} and {@code
 * spiegel.pool.borrow.wait} tagged by kind. H2 in-memory stands in for both databases.
 */
class ApplicationConfigPoolMetricsTest {

  private static final String POSTGRESQL_URL =
      "jdbc:h2:mem:poolmetricswiring;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
  private static final String TRINO_URL = "jdbc:h2:mem:trinopoolmetricswiring;DB_CLOSE_DELAY=-1";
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

  private static ResourceRepository repositoryFor(
      DataSourceProperties dataSource, SimpleMeterRegistry registry) {
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("store", dataSource), Map.of("example", tenant()), List.of(), null, null);
    return new ApplicationConfig(properties)
        .resourceRepository(
            (resource, profile) -> List.of(),
            key -> Optional.empty(),
            TestMeterRegistryProviders.providing(registry));
  }

  private static double borrows(SimpleMeterRegistry registry, String meter, String kind) {
    Counter counter = registry.find(meter).tag("kind", kind).counter();
    return counter == null ? 0 : counter.count();
  }

  private static long waitCount(SimpleMeterRegistry registry, String meter, String kind) {
    Timer timer = registry.find(meter).tag("kind", kind).timer();
    return timer == null ? 0 : timer.count();
  }

  private static void createCountries(String url) throws Exception {
    try (Connection connection = DriverManager.getConnection(url);
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS countries");
      statement.execute("CREATE TABLE countries (code VARCHAR(10), name VARCHAR(100))");
      statement.execute("INSERT INTO countries (code, name) VALUES ('BE', 'Belgie')");
    }
  }

  private static Optional<Graph> queryBelgie(ResourceRepository repository) {
    return repository.findByResource(
        UserContext.of("test", Set.of()),
        new SpResource("https://example.org", "/id", "BE", "document", Map.of(), null),
        new Profile("default"));
  }

  @Test
  void thePostgresqlPoolMetersThroughTheWiredRegistry() throws Exception {
    createCountries(POSTGRESQL_URL);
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
            URI.create(POSTGRESQL_URL),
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
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    ResourceRepository repository = repositoryFor(dataSource, registry);
    try {
      // The boot-time probe already borrowed once.
      assertThat(borrows(registry, PostgresqlConnectionPool.BORROWS_METER, "postgresql"))
          .isEqualTo(1);
      Optional<Graph> description = queryBelgie(repository);
      assertThat(description).isPresent();
      assertThat(borrows(registry, PostgresqlConnectionPool.BORROWS_METER, "postgresql"))
          .isEqualTo(2);
      assertThat(waitCount(registry, PostgresqlConnectionPool.BORROW_WAIT_METER, "postgresql"))
          .isEqualTo(2);
      // The Trino pool's meters stay untouched.
      assertThat(borrows(registry, TrinoConnectionPool.BORROWS_METER, "trino")).isZero();
    } finally {
      ((AutoCloseable) repository).close();
    }
  }

  @Test
  void theTrinoPoolMetersThroughTheWiredRegistry() throws Exception {
    createCountries(TRINO_URL);
    DataSourceProperties.TrinoMapping mapping =
        new DataSourceProperties.TrinoMapping(
            "countries",
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.ColumnMapping(
                    "code", "https://example.org/ns/code", null, null, false),
                new DataSourceProperties.ColumnMapping("name", RDFS_LABEL, null, "nl", false)));
    DataSourceProperties dataSource =
        new DataSourceProperties(
            "trino",
            URI.create(TRINO_URL),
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
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    ResourceRepository repository = repositoryFor(dataSource, registry);
    try {
      // The boot-time probe already borrowed once.
      assertThat(borrows(registry, TrinoConnectionPool.BORROWS_METER, "trino")).isEqualTo(1);
      Optional<Graph> description = queryBelgie(repository);
      assertThat(description).isPresent();
      assertThat(borrows(registry, TrinoConnectionPool.BORROWS_METER, "trino")).isEqualTo(2);
      assertThat(waitCount(registry, TrinoConnectionPool.BORROW_WAIT_METER, "trino")).isEqualTo(2);
      // The PostgreSQL pool's meters stay untouched.
      assertThat(borrows(registry, PostgresqlConnectionPool.BORROWS_METER, "postgresql")).isZero();
    } finally {
      ((AutoCloseable) repository).close();
    }
  }
}
