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

  // Feature 076 (ADR 0104): explicit, mapping-declared casts for numeric id columns.

  private static void createNations() throws SQLException {
    try (Connection connection = DriverManager.getConnection(URL);
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS nations");
      statement.execute("CREATE TABLE nations (id BIGINT, name VARCHAR(100))");
      statement.execute("INSERT INTO nations (id, name) VALUES (1, 'Argentinie')");
      statement.execute("INSERT INTO nations (id, name) VALUES (2, 'Belgie')");
    }
  }

  private static TrinoMapping nationsMapping() {
    return new TrinoMapping(
        "nations",
        "https://example.org/id/{id}",
        List.of(
            new TrinoColumnMapping("id", NS + "id", XSD_INTEGER, null, false),
            new TrinoColumnMapping("name", RDFS_LABEL, null, "nl", false)),
        List.of(new TrinoIdColumnCast("id", "bigint")));
  }

  @Test
  void aNumericIdWithADeclaredCastYieldsTheMappedTriples() throws SQLException {
    createNations();
    TrinoResourceRepository repository = repository(nationsMapping());

    Optional<Graph> description = repository.findByResource(user, resource("1"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/1");
    assertThat(
            graph.contains(
                subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Argentinie", "nl")))
        .isTrue();
    assertThat(
            graph.contains(
                subject,
                rdf.createIRI(NS + "id"),
                rdf.createLiteral("1", rdf.createIRI(XSD_INTEGER))))
        .isTrue();
    assertThat(graph.size()).isEqualTo(2);

    // The second row answers its own id; an absent id is not found.
    assertThat(repository.findByResource(user, resource("2"), profile)).isPresent();
    assertThat(repository.findByResource(user, resource("3"), profile)).isEmpty();
  }

  @Test
  void aValueThatCannotHaveTheDeclaredCastTypeIsNotFound() throws SQLException {
    createNations();
    TrinoResourceRepository repository = repository(nationsMapping());

    // No row can have these ids, so they are not found without querying, like an IRI outside the
    // template — not a query failure.
    assertThat(repository.findByResource(user, resource("abc"), profile)).isEmpty();
    assertThat(repository.findByResource(user, resource("1.5"), profile)).isEmpty();
    assertThat(repository.findByResource(user, resource(""), profile)).isEmpty();
  }

  @Test
  void theGeneratedSqlCarriesTheDeclaredCast() throws SQLException {
    createNations();
    TrinoResourceRepository repository = repository(nationsMapping());

    assertThat(repository.selectSql())
        .isEqualTo("SELECT id, name FROM nations WHERE id = CAST(? AS bigint)");
    // The probe mirrors the cast comparison, so an unknown type or an incomparable column fails
    // the boot instead of the first request.
    assertThat(repository.probeSql())
        .isEqualTo("SELECT id, name FROM nations WHERE id = CAST(NULL AS bigint) AND 1 = 0");
  }

  @Test
  void aMappingWithoutCastsGeneratesTheExactSqlOfPhase1() {
    TrinoMapping mapping = mapping("countries", TEMPLATE);
    assertThat(mapping.idColumnCasts()).isEmpty();

    TrinoResourceRepository repository = repository(mapping);

    assertThat(repository.selectSql())
        .isEqualTo("SELECT code, name, population, note FROM countries WHERE code = ?");
    assertThat(repository.probeSql())
        .isEqualTo("SELECT code, name, population, note FROM countries WHERE 1 = 0");
  }

  @Test
  void aCastAppliesToItsOwnIdColumnOnly() throws SQLException {
    try (Connection connection = DriverManager.getConnection(URL);
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS mixed");
      statement.execute("CREATE TABLE mixed (code VARCHAR(10), id BIGINT, name VARCHAR(100))");
      statement.execute("INSERT INTO mixed (code, id, name) VALUES ('BE', 1, 'Belgie')");
    }
    TrinoResourceRepository repository =
        repository(
            new TrinoMapping(
                "mixed",
                "https://example.org/id/{code}/n/{id}",
                List.of(new TrinoColumnMapping("name", RDFS_LABEL, null, null, false)),
                List.of(new TrinoIdColumnCast("id", "bigint"))));

    // The uncast id column keeps its bare parameter; only the cast column gains the cast.
    assertThat(repository.selectSql())
        .isEqualTo("SELECT code, id, name FROM mixed WHERE code = ? AND id = CAST(? AS bigint)");

    assertThat(
            repository.findByResource(
                user,
                new SpResource("https://example.org", "/id/BE/n", "1", "document", Map.of(), null),
                profile))
        .isPresent();
    // A value that cannot have the declared type of the cast column is not found.
    assertThat(
            repository.findByResource(
                user,
                new SpResource("https://example.org", "/id/BE/n", "x", "document", Map.of(), null),
                profile))
        .isEmpty();
  }

  @Test
  void aDecimalCastLooksUpANumericIdAndNormalisesTheType() throws SQLException {
    try (Connection connection = DriverManager.getConnection(URL);
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS prices");
      statement.execute("CREATE TABLE prices (id DECIMAL(10,2), label VARCHAR(100))");
      statement.execute("INSERT INTO prices (id, label) VALUES (10.50, 'Half')");
    }
    TrinoResourceRepository repository =
        repository(
            new TrinoMapping(
                "prices",
                "https://example.org/id/{id}",
                List.of(new TrinoColumnMapping("label", NS + "label", null, null, false)),
                List.of(new TrinoIdColumnCast("id", "DECIMAL(10, 2)"))));

    // The declared type is inlined normalised (lowercase, no whitespace), built from validated
    // parts only.
    assertThat(repository.selectSql())
        .isEqualTo("SELECT id, label FROM prices WHERE id = CAST(? AS decimal(10,2))");

    assertThat(repository.findByResource(user, resource("10.50"), profile)).isPresent();
    assertThat(repository.findByResource(user, resource("11.00"), profile)).isEmpty();
  }

  @Test
  void anInvalidCastConfigurationFailsFast() {
    // A cast for a column that is not an id column of the subject-template.
    assertThatThrownBy(
            () ->
                repository(
                    new TrinoMapping(
                        "countries",
                        TEMPLATE,
                        COLUMNS,
                        List.of(new TrinoIdColumnCast("name", "bigint")))))
        .isInstanceOf(SourceException.class)
        .hasMessageContaining("not an id column");

    // A duplicate cast for the same id column.
    assertThatThrownBy(
            () ->
                repository(
                    new TrinoMapping(
                        "countries",
                        TEMPLATE,
                        COLUMNS,
                        List.of(
                            new TrinoIdColumnCast("code", "bigint"),
                            new TrinoIdColumnCast("code", "integer")))))
        .isInstanceOf(SourceException.class)
        .hasMessageContaining("several casts");

    // A cast column that is not a valid identifier.
    assertThatThrownBy(
            () ->
                repository(
                    new TrinoMapping(
                        "countries",
                        TEMPLATE,
                        COLUMNS,
                        List.of(new TrinoIdColumnCast("co-de", "bigint")))))
        .isInstanceOf(SourceException.class)
        .hasMessageContaining("no valid column name");

    // A missing type.
    assertThatThrownBy(
            () ->
                repository(
                    new TrinoMapping(
                        "countries",
                        TEMPLATE,
                        COLUMNS,
                        List.of(new TrinoIdColumnCast("code", "  ")))))
        .isInstanceOf(SourceException.class)
        .hasMessageContaining("no SQL type");

    // A type outside the validated shape — inlined into the SQL only after validation.
    assertThatThrownBy(
            () ->
                repository(
                    new TrinoMapping(
                        "countries",
                        TEMPLATE,
                        COLUMNS,
                        List.of(new TrinoIdColumnCast("code", "bigint; DROP TABLE countries")))))
        .isInstanceOf(SourceException.class)
        .hasMessageContaining("invalid SQL type");

    // A type outside the supported numeric types.
    assertThatThrownBy(
            () ->
                repository(
                    new TrinoMapping(
                        "countries",
                        TEMPLATE,
                        COLUMNS,
                        List.of(new TrinoIdColumnCast("code", "varchar")))))
        .isInstanceOf(SourceException.class)
        .hasMessageContaining("unsupported SQL type");

    // Parameters on a type that takes none.
    assertThatThrownBy(
            () ->
                repository(
                    new TrinoMapping(
                        "countries",
                        TEMPLATE,
                        COLUMNS,
                        List.of(new TrinoIdColumnCast("code", "bigint(5)")))))
        .isInstanceOf(SourceException.class)
        .hasMessageContaining("takes none");
  }

  // Feature 097 (ADR 0125): explicit, mapping-declared casts for temporal and uuid id columns.

  private static void createDated() throws SQLException {
    try (Connection connection = DriverManager.getConnection(URL);
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS dated");
      statement.execute("CREATE TABLE dated (id DATE, label VARCHAR(100))");
      statement.execute("INSERT INTO dated VALUES (DATE '2024-01-15', 'New year')");
      statement.execute("INSERT INTO dated VALUES (DATE '2018-11-04', 'DST change')");
    }
  }

  private static void createUuided() throws SQLException {
    try (Connection connection = DriverManager.getConnection(URL);
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS uuided");
      statement.execute("CREATE TABLE uuided (id UUID, label VARCHAR(100))");
      statement.execute(
          "INSERT INTO uuided VALUES (UUID '12345678-1234-1234-1234-123456789abc', 'First')");
      statement.execute(
          "INSERT INTO uuided VALUES (UUID 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee', 'Second')");
    }
  }

  private static void createTimed() throws SQLException {
    // H2 stores a plain TIME at second precision, so the fractional-second exactness is pinned
    // against a real Trino 484 in the container test; whole seconds keep H2 and Trino identical.
    try (Connection connection = DriverManager.getConnection(URL);
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS timed");
      statement.execute("CREATE TABLE timed (id TIME, label VARCHAR(100))");
      statement.execute("INSERT INTO timed VALUES (TIME '12:34:56', 'Standup')");
      statement.execute("INSERT INTO timed VALUES (TIME '00:00:00', 'Midnight')");
    }
  }

  private static TrinoMapping temporalMapping(String table, String type) {
    return new TrinoMapping(
        table,
        "https://example.org/id/{id}",
        List.of(new TrinoColumnMapping("label", RDFS_LABEL, null, null, false)),
        List.of(new TrinoIdColumnCast("id", type)));
  }

  @Test
  void aDateIdWithADeclaredCastYieldsTheMappedTriples() throws SQLException {
    createDated();
    TrinoResourceRepository repository = repository(temporalMapping("dated", "date"));

    // The generated SQL and probe carry the declared cast.
    assertThat(repository.selectSql())
        .isEqualTo("SELECT id, label FROM dated WHERE id = CAST(? AS date)");
    assertThat(repository.probeSql())
        .isEqualTo("SELECT id, label FROM dated WHERE id = CAST(NULL AS date) AND 1 = 0");

    Optional<Graph> description = repository.findByResource(user, resource("2024-01-15"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/2024-01-15");
    assertThat(graph.contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("New year")))
        .isTrue();
    assertThat(graph.size()).isEqualTo(1);

    // The second row answers its own id; an absent date is not found.
    assertThat(repository.findByResource(user, resource("2018-11-04"), profile)).isPresent();
    assertThat(repository.findByResource(user, resource("1900-01-01"), profile)).isEmpty();
  }

  @Test
  void aValueThatCannotHaveTheDeclaredDateTypeIsNotFound() throws SQLException {
    createDated();
    TrinoResourceRepository repository = repository(temporalMapping("dated", "date"));

    // No row can have these ids, so they are not found without querying, like an IRI outside the
    // template — not a query failure. The filter accepts only the canonical zero-padded ISO form;
    // Trino's own cast would accept some of these (1996-1-2), but the filter is deliberately
    // stricter and the database remains the final arbiter for what reaches it.
    assertThat(repository.findByResource(user, resource("abc"), profile)).isEmpty();
    assertThat(repository.findByResource(user, resource("2024-02-30"), profile)).isEmpty();
    assertThat(repository.findByResource(user, resource("2024-1-15"), profile)).isEmpty();
    assertThat(repository.findByResource(user, resource("15-01-2024"), profile)).isEmpty();
    assertThat(repository.findByResource(user, resource("+10000-01-01"), profile)).isEmpty();
    assertThat(repository.findByResource(user, resource(""), profile)).isEmpty();
  }

  @Test
  void aUuidIdWithADeclaredCastYieldsTheMappedTriples() throws SQLException {
    createUuided();
    TrinoResourceRepository repository = repository(temporalMapping("uuided", "uuid"));

    assertThat(repository.selectSql())
        .isEqualTo("SELECT id, label FROM uuided WHERE id = CAST(? AS uuid)");
    assertThat(repository.probeSql())
        .isEqualTo("SELECT id, label FROM uuided WHERE id = CAST(NULL AS uuid) AND 1 = 0");

    Optional<Graph> description =
        repository.findByResource(user, resource("12345678-1234-1234-1234-123456789abc"), profile);

    assertThat(description).isPresent();
    IRI subject = rdf.createIRI("https://example.org/id/12345678-1234-1234-1234-123456789abc");
    assertThat(
            description
                .get()
                .contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("First")))
        .isTrue();

    // The database's cast folds case, so the upper-case form aliases the same row — verified
    // against a real Trino 484 in the container test, like the numeric aliasing of ADR 0104.
    assertThat(
            repository.findByResource(
                user, resource("12345678-1234-1234-1234-123456789ABC"), profile))
        .isPresent();
    // An absent uuid is not found.
    assertThat(
            repository.findByResource(
                user, resource("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"), profile))
        .isEmpty();
  }

  @Test
  void aValueThatCannotHaveTheDeclaredUuidTypeIsNotFound() throws SQLException {
    createUuided();
    TrinoResourceRepository repository = repository(temporalMapping("uuided", "uuid"));

    // '1-1-1-1-1' and the 35-character form parse with java.util.UUID.fromString, but Trino's
    // cast rejects them; the strict shape filter keeps them a not-found instead of a query
    // failure.
    assertThat(repository.findByResource(user, resource("not-a-uuid"), profile)).isEmpty();
    assertThat(repository.findByResource(user, resource("1-1-1-1-1"), profile)).isEmpty();
    assertThat(
            repository.findByResource(
                user, resource("12345678-1234-1234-1234-123456789ab"), profile))
        .isEmpty();
    assertThat(
            repository.findByResource(user, resource("12345678123412341234123456789abc"), profile))
        .isEmpty();
    assertThat(repository.findByResource(user, resource(""), profile)).isEmpty();
  }

  @Test
  void aTimeIdWithADeclaredCastYieldsTheMappedTriples() throws SQLException {
    createTimed();
    TrinoResourceRepository repository = repository(temporalMapping("timed", "time"));

    assertThat(repository.selectSql())
        .isEqualTo("SELECT id, label FROM timed WHERE id = CAST(? AS time)");
    assertThat(repository.probeSql())
        .isEqualTo("SELECT id, label FROM timed WHERE id = CAST(NULL AS time) AND 1 = 0");

    Optional<Graph> description = repository.findByResource(user, resource("12:34:56"), profile);

    assertThat(description).isPresent();
    IRI subject = rdf.createIRI("https://example.org/id/12:34:56");
    assertThat(
            description
                .get()
                .contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Standup")))
        .isTrue();

    // The second row answers its own id; an absent time is not found.
    assertThat(repository.findByResource(user, resource("00:00:00"), profile)).isPresent();
    assertThat(repository.findByResource(user, resource("01:02:03"), profile)).isEmpty();
  }

  @Test
  void aValueThatCannotHaveTheDeclaredTimeTypeIsNotFound() throws SQLException {
    createTimed();
    TrinoResourceRepository repository = repository(temporalMapping("timed", "time"));

    assertThat(repository.findByResource(user, resource("24:00:00"), profile)).isEmpty();
    assertThat(repository.findByResource(user, resource("12:34:60"), profile)).isEmpty();
    assertThat(repository.findByResource(user, resource("abc"), profile)).isEmpty();
    assertThat(repository.findByResource(user, resource(""), profile)).isEmpty();
    // The HH:mm form is valid and casts to zero seconds, which no row has here.
    assertThat(repository.findByResource(user, resource("12:34"), profile)).isEmpty();
  }

  @Test
  void anUnsupportedTemporalCastTypeFailsFast() {
    // timestamp: Trino's cast accepts only the space-separated form, which is illegal in the
    // resource IRI the lookup matches against, and rejects the ISO T form — ADR 0125 records the
    // evidence, so the declaration fails the boot instead of failing per request.
    assertThatThrownBy(() -> repository(temporalMapping("dated", "timestamp")))
        .isInstanceOf(SourceException.class)
        .hasMessageContaining("unsupported SQL type");

    // time with time zone: the type name carries spaces, outside the validated single-word shape.
    assertThatThrownBy(() -> repository(temporalMapping("dated", "time with time zone")))
        .isInstanceOf(SourceException.class)
        .hasMessageContaining("invalid SQL type");

    // The whitespace-stripped form of that name is not a type Trino knows either.
    assertThatThrownBy(() -> repository(temporalMapping("dated", "timestampwithtimezone")))
        .isInstanceOf(SourceException.class)
        .hasMessageContaining("unsupported SQL type");

    // Precision-qualified temporal types stay behind the parameters rule: only decimal and
    // numeric take parameters in a declared cast.
    assertThatThrownBy(() -> repository(temporalMapping("dated", "time(3)")))
        .isInstanceOf(SourceException.class)
        .hasMessageContaining("takes none");
  }
}
