package be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.PostgresqlMapping;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.RDF;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests of the PostgreSQL data source (feature 046, FR-DS-02, phase 1) against H2 in-memory in
 * PostgreSQL compatibility mode: a known id yields the mapped triples, an unknown id yields not
 * found, and an unknown table or column fails fast at construction.
 */
class PostgresqlResourceRepositoryTest {

  private static final String URL = "jdbc:h2:mem:countries;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
  private static final String TEMPLATE = "https://example.org/id/{code}";
  private static final String NS = "https://example.org/ns/";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String XSD_INTEGER = "http://www.w3.org/2001/XMLSchema#integer";

  private static final List<PostgresqlColumnMapping> COLUMNS =
      List.of(
          new PostgresqlColumnMapping("code", NS + "code", null, null, false),
          new PostgresqlColumnMapping("name", RDFS_LABEL, null, "nl", false),
          new PostgresqlColumnMapping("population", NS + "population", XSD_INTEGER, null, false),
          new PostgresqlColumnMapping("note", NS + "note", null, null, false));

  private final RDF rdf = new SimpleRDF();
  private final UserContext user = UserContext.of("test", Set.of());
  private final Profile profile = new Profile("default");

  @BeforeEach
  void setUp() throws SQLException {
    try (Connection connection = DriverManager.getConnection(URL);
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS countries");
      statement.execute(
          "CREATE TABLE countries (code VARCHAR(10), name VARCHAR(100), population INT, note"
              + " VARCHAR(100))");
      statement.execute(
          "INSERT INTO countries (code, name, population, note) VALUES ('BE', 'Belgie', 11700000,"
              + " NULL)");
      statement.execute(
          "INSERT INTO countries (code, name, population, note) VALUES ('NL', 'Nederland',"
              + " 18000000, 'Low lands')");
    }
  }

  private static PostgresqlResourceRepository repository(PostgresqlMapping mapping) {
    return new PostgresqlResourceRepository(URL, mapping, null, null);
  }

  private static PostgresqlMapping mapping(String table, String subjectTemplate) {
    return new PostgresqlMapping(table, subjectTemplate, COLUMNS);
  }

  private static SpResource resource(String localid) {
    return new SpResource("https://example.org", "/id", localid, "document", Map.of(), null);
  }

  @Test
  void knownIdYieldsTheMappedTriples() {
    PostgresqlResourceRepository repository = repository(mapping("countries", TEMPLATE));

    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);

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
    // The NULL note of the BE row produces no triple.
    assertThat(graph.size()).isEqualTo(3);
  }

  @Test
  void nonNullValuesAllBecomeTriples() {
    PostgresqlResourceRepository repository = repository(mapping("countries", TEMPLATE));

    Optional<Graph> description = repository.findByResource(user, resource("NL"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/NL");
    assertThat(graph.contains(subject, rdf.createIRI(NS + "note"), rdf.createLiteral("Low lands")))
        .isTrue();
    assertThat(graph.size()).isEqualTo(4);
  }

  @Test
  void unknownIdYieldsNotFound() {
    PostgresqlResourceRepository repository = repository(mapping("countries", TEMPLATE));

    assertThat(repository.findByResource(user, resource("XX"), profile)).isEmpty();
  }

  @Test
  void anIriOutsideTheTemplateYieldsNotFound() {
    PostgresqlResourceRepository repository = repository(mapping("countries", TEMPLATE));
    SpResource other =
        new SpResource("https://other.example.org", "/id", "BE", "document", Map.of(), null);

    assertThat(repository.findByResource(user, other, profile)).isEmpty();
  }

  @Test
  void rowsWithTheSameIdMergeIntoOneDescription() throws SQLException {
    try (Connection connection = DriverManager.getConnection(URL);
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS dup");
      statement.execute("CREATE TABLE dup (code VARCHAR(10), name VARCHAR(100))");
      statement.execute("INSERT INTO dup (code, name) VALUES ('BE', 'Belgie')");
      statement.execute("INSERT INTO dup (code, name) VALUES ('BE', 'Belgium')");
    }
    PostgresqlResourceRepository repository =
        repository(
            new PostgresqlMapping(
                "dup",
                TEMPLATE,
                List.of(new PostgresqlColumnMapping("name", RDFS_LABEL, null, null, false))));

    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    assertThat(graph.contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Belgie")))
        .isTrue();
    assertThat(graph.contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Belgium")))
        .isTrue();
    assertThat(graph.size()).isEqualTo(2);
  }

  @Test
  void aTemplateWithSeveralPlaceholdersWheresOnEveryIdColumn() {
    PostgresqlResourceRepository repository =
        repository(mapping("countries", "https://example.org/id/{code}/name/{name}"));

    Optional<Graph> description =
        repository.findByResource(
            user,
            new SpResource(
                "https://example.org", "/id/BE/name", "Belgie", "document", Map.of(), null),
            profile);

    assertThat(description).isPresent();
    // The BE row: code, name and population become triples; its NULL note does not.
    assertThat(description.get().size()).isEqualTo(3);
    // The middle literal does not match, so no query runs and nothing is found.
    assertThat(
            repository.findByResource(
                user,
                new SpResource(
                    "https://example.org", "/id/BE/other", "Belgie", "document", Map.of(), null),
                profile))
        .isEmpty();
  }

  @Test
  void anUnknownTableFailsFast() {
    assertThatThrownBy(() -> repository(mapping("unknown_table", TEMPLATE)))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void anUnknownMappedColumnFailsFast() {
    assertThatThrownBy(
            () ->
                repository(
                    new PostgresqlMapping(
                        "countries",
                        TEMPLATE,
                        List.of(
                            new PostgresqlColumnMapping(
                                "unknown_column", NS + "x", null, null, false)))))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void anUnknownTemplateColumnFailsFast() {
    // 'nonexistent' is no SQL keyword: H2 would read 'unknown' as the boolean literal.
    assertThatThrownBy(
            () -> repository(mapping("countries", "https://example.org/id/{nonexistent}")))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aTemplateWithoutAPlaceholderFailsFast() {
    assertThatThrownBy(() -> repository(mapping("countries", "https://example.org/id/BE")))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void adjacentPlaceholdersFailFast() {
    assertThatThrownBy(
            () -> repository(mapping("countries", "https://example.org/id/{code}{name}")))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void anInvalidTableNameFailsFast() {
    assertThatThrownBy(() -> repository(mapping("countries; DROP TABLE countries", TEMPLATE)))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aMissingTableOrTemplateFailsFast() {
    assertThatThrownBy(() -> repository(new PostgresqlMapping(null, TEMPLATE, COLUMNS)))
        .isInstanceOf(SourceException.class);
    assertThatThrownBy(() -> repository(new PostgresqlMapping("countries", null, COLUMNS)))
        .isInstanceOf(SourceException.class);
    assertThatThrownBy(() -> new PostgresqlResourceRepository(URL, null, null, null))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void credentialsAreResolvedFromTheSecretStore() throws SQLException {
    // A database of its own, created by the first connection with its credentials.
    String url = "jdbc:h2:mem:cred;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
    Properties credentials = new Properties();
    credentials.setProperty("user", "sa");
    credentials.setProperty("password", "secret");
    try (Connection connection = DriverManager.getConnection(url, credentials);
        Statement statement = connection.createStatement()) {
      statement.execute("CREATE TABLE countries (code VARCHAR(10))");
      statement.execute("INSERT INTO countries (code) VALUES ('BE')");
    }
    PostgresqlMapping mapping =
        new PostgresqlMapping(
            "countries",
            TEMPLATE,
            List.of(new PostgresqlColumnMapping("code", NS + "code", null, null, false)));

    PostgresqlResourceRepository repository =
        new PostgresqlResourceRepository(url, mapping, "key", key -> Optional.of("sa:secret"));
    assertThat(repository.findByResource(user, resource("BE"), profile)).isPresent();

    // The wrong password fails the construction probe, so it fails fast.
    assertThatThrownBy(
            () ->
                new PostgresqlResourceRepository(
                    url, mapping, "key", key -> Optional.of("sa:wrong")))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aSecretSplitsIntoUserAndPasswordAtTheFirstColon() {
    Properties credentials = PostgresqlConnections.credentialsOf("alice:s3cret");
    assertThat(credentials.getProperty("user")).isEqualTo("alice");
    assertThat(credentials.getProperty("password")).isEqualTo("s3cret");

    // The password may contain colons itself.
    assertThat(PostgresqlConnections.credentialsOf("alice:s3:cret").getProperty("password"))
        .isEqualTo("s3:cret");

    // A secret without a colon is a user name without a password.
    Properties userOnly = PostgresqlConnections.credentialsOf("alice");
    assertThat(userOnly.getProperty("user")).isEqualTo("alice");
    assertThat(userOnly.getProperty("password")).isNull();
  }
}
