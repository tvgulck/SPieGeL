package be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.PostgresqlMapping;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.apache.commons.rdf.api.Graph;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests of the repository's pooling (feature 063, ADR 0091) against H2 in-memory in PostgreSQL
 * compatibility mode: the boot-time probe and every query borrow from the same pool, sequential
 * queries reuse one physical connection, concurrent queries share the bounded pool, and closing the
 * repository closes the pool.
 */
class PostgresqlResourceRepositoryPoolingTest {

  private static final String URL = "jdbc:h2:mem:poolrepo;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
  private static final String TEMPLATE = "https://example.org/id/{code}";
  private static final String NS = "https://example.org/ns/";

  private static final List<PostgresqlColumnMapping> COLUMNS =
      List.of(
          new PostgresqlColumnMapping("code", NS + "code", null, null, false),
          new PostgresqlColumnMapping(
              "name", "http://www.w3.org/2000/01/rdf-schema#label", null, "nl", false));

  private final UserContext user = UserContext.of("test", Set.of());
  private final Profile profile = new Profile("default");

  @BeforeEach
  void setUp() throws SQLException {
    try (Connection connection = DriverManager.getConnection(URL);
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS countries");
      statement.execute("CREATE TABLE countries (code VARCHAR(10), name VARCHAR(100))");
      statement.execute("INSERT INTO countries (code, name) VALUES ('BE', 'Belgie')");
      statement.execute("INSERT INTO countries (code, name) VALUES ('NL', 'Nederland')");
    }
  }

  private static PostgresqlResourceRepository repository(PostgresqlPoolOptions options) {
    return new PostgresqlResourceRepository(
        URL, new PostgresqlMapping("countries", TEMPLATE, COLUMNS), null, null, options);
  }

  private static SpResource resource(String localid) {
    return new SpResource("https://example.org", "/id", localid, "document", Map.of(), null);
  }

  @Test
  void theProbeAndEveryQueryReuseOnePooledConnection() {
    try (PostgresqlResourceRepository repository =
        repository(new PostgresqlPoolOptions(5, Duration.ofSeconds(5), Duration.ofSeconds(5)))) {
      // The construction probe opened one physical connection and returned it to the pool.
      assertThat(repository.pool().totalCreated()).isEqualTo(1);
      assertThat(repository.pool().idleCount()).isEqualTo(1);

      for (int i = 0; i < 4; i++) {
        Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);
        assertThat(description).isPresent();
        assertThat(description.get().size()).isEqualTo(2);
      }

      // Four queries later the pool still holds that single physical connection: full reuse.
      assertThat(repository.pool().totalCreated()).isEqualTo(1);
      assertThat(repository.pool().physicalCount()).isEqualTo(1);
      assertThat(repository.pool().idleCount()).isEqualTo(1);
    }
  }

  @Test
  void theDefaultConstructorPoolsWithTheDocumentedDefaults() {
    try (PostgresqlResourceRepository repository =
        new PostgresqlResourceRepository(
            URL, new PostgresqlMapping("countries", TEMPLATE, COLUMNS), null, null)) {
      assertThat(repository.findByResource(user, resource("NL"), profile)).isPresent();
      assertThat(repository.findByResource(user, resource("BE"), profile)).isPresent();
      assertThat(repository.pool().totalCreated()).isEqualTo(1);
    }
  }

  /**
   * NFR-OPS-02 (bounded-concurrency clause): concurrent repository queries share the bounded pool;
   * physical connections stay within its configured maximum.
   */
  @Test
  void concurrentQueriesShareTheBoundedPool() throws Exception {
    int threads = 8;
    int queriesPerThread = 10;
    try (PostgresqlResourceRepository repository =
            repository(
                new PostgresqlPoolOptions(2, Duration.ofSeconds(10), Duration.ofSeconds(5)));
        ExecutorService executor = Executors.newFixedThreadPool(threads)) {
      CountDownLatch start = new CountDownLatch(1);
      List<Future<?>> futures = new ArrayList<>();
      for (int t = 0; t < threads; t++) {
        int thread = t;
        futures.add(
            executor.submit(
                () -> {
                  start.await();
                  for (int i = 0; i < queriesPerThread; i++) {
                    // Alternating ids: every query must answer its own row, never another's.
                    String id = (thread + i) % 2 == 0 ? "BE" : "NL";
                    Optional<Graph> description =
                        repository.findByResource(user, resource(id), profile);
                    assertThat(description).isPresent();
                    assertThat(description.get().size()).isEqualTo(2);
                  }
                  return null;
                }));
      }
      start.countDown();
      for (Future<?> future : futures) {
        future.get(30, TimeUnit.SECONDS);
      }

      // Eighty concurrent queries over a pool of two: never more than two physical connections.
      assertThat(repository.pool().totalCreated()).isLessThanOrEqualTo(2);
      assertThat(repository.pool().physicalCount()).isLessThanOrEqualTo(2);
      assertThat(repository.pool().idleCount()).isEqualTo(repository.pool().physicalCount());
    }
  }

  @Test
  void closingTheRepositoryClosesThePool() {
    PostgresqlResourceRepository repository =
        repository(new PostgresqlPoolOptions(5, Duration.ofSeconds(5), Duration.ofSeconds(5)));
    assertThat(repository.findByResource(user, resource("BE"), profile)).isPresent();
    assertThat(repository.pool().physicalCount()).isEqualTo(1);

    repository.close();

    assertThat(repository.pool().isClosed()).isTrue();
    assertThat(repository.pool().physicalCount()).isZero();
  }
}
