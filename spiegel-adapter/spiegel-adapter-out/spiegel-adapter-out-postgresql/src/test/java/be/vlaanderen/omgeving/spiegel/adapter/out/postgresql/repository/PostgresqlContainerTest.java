package be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.PostgresqlMapping;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.RDF;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Opt-in integration test of the PostgreSQL data source (feature 046, FR-DS-02, phase 1) against a
 * real PostgreSQL in a Testcontainers container. The test is **skipped by default**: it runs only
 * when {@code -Dspiegel.test.postgresql.testcontainers=true} is set, and even then only when Docker
 * is available ({@code @Testcontainers(disabledWithoutDocker = true)} skips it otherwise). The
 * default build never starts a container and never pulls an image.
 */
@Testcontainers(disabledWithoutDocker = true)
@EnabledIfSystemProperty(named = "spiegel.test.postgresql.testcontainers", matches = "true")
class PostgresqlContainerTest {

  @Container
  private static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"));

  private static final String TEMPLATE = "https://example.org/id/{code}";
  private static final String NS = "https://example.org/ns/";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String XSD_INTEGER = "http://www.w3.org/2001/XMLSchema#integer";

  private final RDF rdf = new SimpleRDF();
  private final UserContext user = UserContext.of("test", Set.of());
  private final Profile profile = new Profile("default");

  @Test
  void mappedTriplesAgainstARealPostgresql() throws Exception {
    try (Connection connection =
            DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Statement statement = connection.createStatement()) {
      statement.execute(
          "CREATE TABLE countries (code VARCHAR(10), name VARCHAR(100), population INT, note"
              + " VARCHAR(100))");
      statement.execute(
          "INSERT INTO countries (code, name, population, note) VALUES ('BE', 'Belgie', 11700000,"
              + " NULL)");
    }
    PostgresqlMapping mapping =
        new PostgresqlMapping(
            "countries",
            TEMPLATE,
            List.of(
                new PostgresqlColumnMapping("code", NS + "code", null, null, false),
                new PostgresqlColumnMapping("name", RDFS_LABEL, null, "nl", false),
                new PostgresqlColumnMapping(
                    "population", NS + "population", XSD_INTEGER, null, false),
                new PostgresqlColumnMapping("note", NS + "note", null, null, false)));
    // The credential-key mechanism supplies the JDBC user and password, like the bootstrap wires
    // it: the secret store resolves the key to a username:password secret.
    PostgresqlResourceRepository repository =
        new PostgresqlResourceRepository(
            POSTGRES.getJdbcUrl(),
            mapping,
            "key",
            key -> Optional.of(POSTGRES.getUsername() + ":" + POSTGRES.getPassword()));

    Optional<Graph> description =
        repository.findByResource(
            user,
            new SpResource("https://example.org", "/id", "BE", "document", Map.of(), null),
            profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    assertThat(graph.contains(subject, rdf.createIRI(NS + "code"), rdf.createLiteral("BE")))
        .isTrue();
    assertThat(
            graph.contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Belgie", "nl")))
        .isTrue();
    assertThat(
            graph.contains(
                subject,
                rdf.createIRI(NS + "population"),
                rdf.createLiteral("11700000", rdf.createIRI(XSD_INTEGER))))
        .isTrue();
    assertThat(graph.size()).isEqualTo(3);

    // An unknown id is not found.
    assertThat(
            repository.findByResource(
                user,
                new SpResource("https://example.org", "/id", "XX", "document", Map.of(), null),
                profile))
        .isEmpty();
  }
}
