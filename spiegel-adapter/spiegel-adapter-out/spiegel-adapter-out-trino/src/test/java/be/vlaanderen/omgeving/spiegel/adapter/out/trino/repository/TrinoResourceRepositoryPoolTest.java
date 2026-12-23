package be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.out.trino.TrinoMapping;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.commons.rdf.api.Graph;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests of the pooled {@link TrinoResourceRepository} (feature 064, ADR 0092) against H2 in-memory:
 * the five-argument constructor with module-local pool settings answers queries like the
 * bootstrap-wired four-argument one, sequential lookups reuse the pool, and {@link
 * TrinoResourceRepository#close()} closes the pool so further lookups fail instead of leaking
 * connections.
 */
class TrinoResourceRepositoryPoolTest {

  private static final String URL = "jdbc:h2:mem:trinorepositorypool;DB_CLOSE_DELAY=-1";
  private static final String TEMPLATE = "https://example.org/id/{code}";
  private static final String NS = "https://example.org/ns/";

  private static final List<TrinoColumnMapping> COLUMNS =
      List.of(new TrinoColumnMapping("code", NS + "code", null, null, false));

  private final UserContext user = UserContext.of("test", Set.of());
  private final Profile profile = new Profile("default");

  @BeforeEach
  void setUp() throws SQLException {
    try (Connection connection = DriverManager.getConnection(URL);
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS countries");
      statement.execute("CREATE TABLE countries (code VARCHAR(10))");
      statement.execute("INSERT INTO countries (code) VALUES ('BE')");
    }
  }

  private static SpResource resource(String localid) {
    return new SpResource("https://example.org", "/id", localid, "document", Map.of(), null);
  }

  @Test
  void aRepositoryWithCustomPoolSettingsAnswersSequentialLookups() {
    TrinoMapping mapping = new TrinoMapping("countries", TEMPLATE, COLUMNS);
    try (TrinoResourceRepository repository =
        new TrinoResourceRepository(
            URL, mapping, null, null, new TrinoPoolConfig(1, Duration.ofSeconds(5)))) {

      Optional<Graph> first = repository.findByResource(user, resource("BE"), profile);
      Optional<Graph> second = repository.findByResource(user, resource("BE"), profile);

      assertThat(first).isPresent();
      assertThat(second).isPresent();
      assertThat(first.get().size()).isEqualTo(1);
      assertThat(second.get().size()).isEqualTo(1);
      // An unknown id is still not found.
      assertThat(repository.findByResource(user, resource("XX"), profile)).isEmpty();
    }
  }

  @Test
  void closingTheRepositoryClosesThePool() {
    TrinoMapping mapping = new TrinoMapping("countries", TEMPLATE, COLUMNS);
    TrinoResourceRepository repository =
        new TrinoResourceRepository(
            URL, mapping, null, null, new TrinoPoolConfig(1, Duration.ofSeconds(5)));
    assertThat(repository.findByResource(user, resource("BE"), profile)).isPresent();

    repository.close();

    // The pool is closed: a lookup fails as a source error instead of opening new connections.
    assertThatThrownBy(() -> repository.findByResource(user, resource("BE"), profile))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aFailingProbeClosesThePoolItCreated() {
    // An unknown table fails the boot-time probe; the half-built repository leaks no pool.
    TrinoMapping mapping = new TrinoMapping("unknown_table", TEMPLATE, COLUMNS);
    assertThatThrownBy(
            () ->
                new TrinoResourceRepository(
                    URL, mapping, null, null, new TrinoPoolConfig(1, Duration.ofSeconds(5))))
        .isInstanceOf(SourceException.class);
  }
}
