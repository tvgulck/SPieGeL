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
 * Tests of the Trino data source (feature 049, FR-DS-02, phase 1) against H2 in-memory: the lookup
 * SQL is standard SQL ({@code SELECT ... FROM ... WHERE <column> = ?}), so plain H2 answers it — H2
 * has no Trino compatibility mode. A known id yields the mapped triples, an unknown id yields not
 * found, and an unknown table or column fails fast at construction. The Trino dialect differences
 * (identifier folding, the textual representation of Trino types) are only verified by the opt-in
 * container test against a real Trino.
 */
class TrinoResourceRepositoryTest {

  private static final String URL = "jdbc:h2:mem:trino;DB_CLOSE_DELAY=-1";
  private static final String TEMPLATE = "https://example.org/id/{code}";
  private static final String NS = "https://example.org/ns/";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String XSD_INTEGER = "http://www.w3.org/2001/XMLSchema#integer";

  private static final List<TrinoColumnMapping> COLUMNS =
      List.of(
          new TrinoColumnMapping("code", NS + "code", null, null, false),
          new TrinoColumnMapping("name", RDFS_LABEL, null, "nl", false),
          new TrinoColumnMapping("population", NS + "population", XSD_INTEGER, null, false),
          new TrinoColumnMapping("note", NS + "note", null, null, false));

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

  private static TrinoResourceRepository repository(TrinoMapping mapping) {
    return new TrinoResourceRepository(URL, mapping, null, null);
  }

  private static TrinoMapping mapping(String table, String subjectTemplate) {
    return new TrinoMapping(table, subjectTemplate, COLUMNS);
  }

  private static SpResource resource(String localid) {
    return new SpResource("https://example.org", "/id", localid, "document", Map.of(), null);
  }

  @Test
  void knownIdYieldsTheMappedTriples() {
    TrinoResourceRepository repository = repository(mapping("countries", TEMPLATE));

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
    TrinoResourceRepository repository = repository(mapping("countries", TEMPLATE));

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
    TrinoResourceRepository repository = repository(mapping("countries", TEMPLATE));

    assertThat(repository.findByResource(user, resource("XX"), profile)).isEmpty();
  }

  @Test
  void anIriOutsideTheTemplateYieldsNotFound() {
    TrinoResourceRepository repository = repository(mapping("countries", TEMPLATE));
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
    TrinoResourceRepository repository =
        repository(
            new TrinoMapping(
                "dup",
                TEMPLATE,
                List.of(new TrinoColumnMapping("name", RDFS_LABEL, null, null, false))));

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
    TrinoResourceRepository repository =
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
  void aQualifiedTableNameIsAccepted() throws SQLException {
    // A Trino table name is usually fully qualified (catalog.schema.table); the identifier
    // validation accepts each part. H2 answers the qualified name with its own catalog/schema.
    try (Connection connection = DriverManager.getConnection(URL);
        Statement statement = connection.createStatement()) {
      statement.execute("CREATE SCHEMA IF NOT EXISTS qualified");
      statement.execute("DROP TABLE IF EXISTS qualified.countries");
      statement.execute(
          "CREATE TABLE qualified.countries (code VARCHAR(10), name VARCHAR(100), population INT,"
              + " note VARCHAR(100))");
      statement.execute(
          "INSERT INTO qualified.countries (code, name, population, note) VALUES ('BE', 'Belgie',"
              + " 11700000, NULL)");
    }
    TrinoResourceRepository repository = repository(mapping("qualified.countries", TEMPLATE));

    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);

    assertThat(description).isPresent();
    assertThat(description.get().size()).isEqualTo(3);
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
                    new TrinoMapping(
                        "countries",
                        TEMPLATE,
                        List.of(
                            new TrinoColumnMapping(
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
    assertThatThrownBy(() -> repository(new TrinoMapping(null, TEMPLATE, COLUMNS)))
        .isInstanceOf(SourceException.class);
    assertThatThrownBy(() -> repository(new TrinoMapping("countries", null, COLUMNS)))
        .isInstanceOf(SourceException.class);
    assertThatThrownBy(() -> new TrinoResourceRepository(URL, null, null, null))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void credentialsAreResolvedFromTheSecretStore() throws SQLException {
    // A database of its own, created by the first connection with its credentials.
    String url = "jdbc:h2:mem:trinocred;DB_CLOSE_DELAY=-1";
    Properties credentials = new Properties();
    credentials.setProperty("user", "sa");
    credentials.setProperty("password", "secret");
    try (Connection connection = DriverManager.getConnection(url, credentials);
        Statement statement = connection.createStatement()) {
      statement.execute("CREATE TABLE countries (code VARCHAR(10))");
      statement.execute("INSERT INTO countries (code) VALUES ('BE')");
    }
    TrinoMapping mapping =
        new TrinoMapping(
            "countries",
            TEMPLATE,
            List.of(new TrinoColumnMapping("code", NS + "code", null, null, false)));

    TrinoResourceRepository repository =
        new TrinoResourceRepository(url, mapping, "key", key -> Optional.of("sa:secret"));
    assertThat(repository.findByResource(user, resource("BE"), profile)).isPresent();

    // The wrong password fails the construction probe, so it fails fast.
    assertThatThrownBy(
            () -> new TrinoResourceRepository(url, mapping, "key", key -> Optional.of("sa:wrong")))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aSecretSplitsIntoUserAndPasswordAtTheFirstColon() {
    Properties credentials = TrinoConnections.credentialsOf("alice:s3cret");
    assertThat(credentials.getProperty("user")).isEqualTo("alice");
    assertThat(credentials.getProperty("password")).isEqualTo("s3cret");

    // The password may contain colons itself.
    assertThat(TrinoConnections.credentialsOf("alice:s3:cret").getProperty("password"))
        .isEqualTo("s3:cret");

    // A secret without a colon is a user name without a password.
    Properties userOnly = TrinoConnections.credentialsOf("alice");
    assertThat(userOnly.getProperty("user")).isEqualTo("alice");
    assertThat(userOnly.getProperty("password")).isNull();
  }

  @Test
  void iriColumnYieldsAResourceTriple() throws SQLException {
    try (Connection connection = DriverManager.getConnection(URL);
        Statement statement = connection.createStatement()) {
      statement.execute(
          "INSERT INTO countries (code, name, population, note) VALUES ('DE', 'Duitsland',"
              + " 84000000, 'https://example.org/countries/DE')");
    }
    TrinoResourceRepository repository =
        repository(
            new TrinoMapping(
                "countries",
                TEMPLATE,
                List.of(new TrinoColumnMapping("note", NS + "sameAs", null, null, true))));

    Optional<Graph> description = repository.findByResource(user, resource("DE"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/DE");
    assertThat(
            graph.contains(
                subject,
                rdf.createIRI(NS + "sameAs"),
                rdf.createIRI("https://example.org/countries/DE")))
        .isTrue();
    assertThat(graph.size()).isEqualTo(1);
  }
}
