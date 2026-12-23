package be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.out.trino.TrinoMapping;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.sql.Connection;
import java.sql.SQLException;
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
import org.testcontainers.trino.TrinoContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Opt-in integration test of the Trino data source (feature 049, FR-DS-02, phase 1) against a real
 * Trino in a Testcontainers container. The test is **skipped by default**: it runs only when {@code
 * -Dspiegel.test.trino.testcontainers=true} is set, and even then only when Docker is available
 * ({@code @Testcontainers(disabledWithoutDocker = true)} skips it otherwise). The default build
 * never starts a container and never pulls an image.
 *
 * <p>The test reads the {@code tpch.tiny.nation} table that ships with the {@code trinodb/trino}
 * image (the tpch connector is read-only, so no DDL is possible). The first test looks up by the
 * {@code varchar} {@code name} column, as phase 1 did; the second (feature 076, ADR 0104) looks up
 * by the {@code bigint} {@code nationkey} column with its cast declared in the mapping — the
 * repository then generates {@code CAST(? AS bigint)} and binds the value with {@code setLong},
 * because Trino does not implicitly compare a numeric column to a varchar parameter.
 *
 * <p>Since feature 097 (ADR 0125) the class also covers the temporal and uuid id casts against the
 * same real Trino 484: a {@code date} id on the {@code date} {@code orderdate} column of {@code
 * tpch.tiny.orders} (no DDL needed), and {@code uuid} and {@code time} ids on tables created in the
 * {@code memory} catalog that ships with the same image (tpch has no such columns and is
 * read-only). The scenarios pin what the development experiments established: the explicit cast
 * answers where a bare varchar comparison fails, fractional seconds match exactly, malformed values
 * are not found, and a cast on an incomparable column fails the boot probe.
 */
@Testcontainers(disabledWithoutDocker = true)
@EnabledIfSystemProperty(named = "spiegel.test.trino.testcontainers", matches = "true")
class TrinoContainerTest {

  @Container
  private static final TrinoContainer TRINO =
      new TrinoContainer(DockerImageName.parse("trinodb/trino:484")).withDatabaseName("tpch");

  private static final String TEMPLATE = "https://example.org/id/{name}";
  private static final String NS = "https://example.org/ns/";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String XSD_INTEGER = "http://www.w3.org/2001/XMLSchema#integer";

  private final RDF rdf = new SimpleRDF();
  private final UserContext user = UserContext.of("test", Set.of());
  private final Profile profile = new Profile("default");

  @Test
  void mappedTriplesAgainstARealTrino() {
    TrinoMapping mapping =
        new TrinoMapping(
            "tpch.tiny.nation",
            TEMPLATE,
            List.of(
                new TrinoColumnMapping("nationkey", NS + "nationkey", XSD_INTEGER, null, false),
                new TrinoColumnMapping("name", RDFS_LABEL, null, "en", false),
                new TrinoColumnMapping("regionkey", NS + "regionkey", XSD_INTEGER, null, false),
                new TrinoColumnMapping("comment", NS + "comment", null, null, false)));
    // The credential-key mechanism supplies the JDBC user and password, like the bootstrap wires
    // it: the secret store resolves the key to a username:password secret.
    TrinoResourceRepository repository =
        new TrinoResourceRepository(
            TRINO.getJdbcUrl(),
            mapping,
            "key",
            key -> Optional.of(TRINO.getUsername() + ":" + TRINO.getPassword()));

    Optional<Graph> description =
        repository.findByResource(
            user,
            new SpResource("https://example.org", "/id", "ARGENTINA", "document", Map.of(), null),
            profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/ARGENTINA");
    assertThat(
            graph.contains(
                subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("ARGENTINA", "en")))
        .isTrue();
    assertThat(
            graph.contains(
                subject,
                rdf.createIRI(NS + "nationkey"),
                rdf.createLiteral("1", rdf.createIRI(XSD_INTEGER))))
        .isTrue();
    assertThat(
            graph.contains(
                subject,
                rdf.createIRI(NS + "regionkey"),
                rdf.createLiteral("1", rdf.createIRI(XSD_INTEGER))))
        .isTrue();
    // The comment column produces a plain literal triple as well.
    assertThat(graph.size()).isEqualTo(4);

    // An unknown id is not found.
    assertThat(
            repository.findByResource(
                user,
                new SpResource(
                    "https://example.org", "/id", "ATLANTIS", "document", Map.of(), null),
                profile))
        .isEmpty();
  }

  @Test
  void aNumericIdColumnWithADeclaredCastAgainstARealTrino() {
    // Feature 076 (ADR 0104): the id column is the bigint nationkey with its cast declared in the
    // mapping. Verified during development against a locally run Trino 484 (no Docker here); this
    // opt-in test pins the same scenario for a Docker-enabled build.
    TrinoMapping mapping =
        new TrinoMapping(
            "tpch.tiny.nation",
            "https://example.org/id/{nationkey}",
            List.of(
                new TrinoColumnMapping("nationkey", NS + "nationkey", XSD_INTEGER, null, false),
                new TrinoColumnMapping("name", RDFS_LABEL, null, "en", false)),
            List.of(new TrinoIdColumnCast("nationkey", "bigint")));
    TrinoResourceRepository repository =
        new TrinoResourceRepository(
            TRINO.getJdbcUrl(),
            mapping,
            "key",
            key -> Optional.of(TRINO.getUsername() + ":" + TRINO.getPassword()));

    Optional<Graph> description =
        repository.findByResource(
            user,
            new SpResource("https://example.org", "/id", "1", "document", Map.of(), null),
            profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/1");
    assertThat(
            graph.contains(
                subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("ARGENTINA", "en")))
        .isTrue();
    assertThat(
            graph.contains(
                subject,
                rdf.createIRI(NS + "nationkey"),
                rdf.createLiteral("1", rdf.createIRI(XSD_INTEGER))))
        .isTrue();

    // An absent id, and a value that cannot have the declared type, are not found.
    assertThat(
            repository.findByResource(
                user,
                new SpResource("https://example.org", "/id", "999", "document", Map.of(), null),
                profile))
        .isEmpty();
    assertThat(
            repository.findByResource(
                user,
                new SpResource("https://example.org", "/id", "abc", "document", Map.of(), null),
                profile))
        .isEmpty();
  }

  // Feature 097 (ADR 0125): temporal and uuid id casts against the same real Trino 484.

  /** Opens a connection the way the repository does, for the DDL the scenarios need. */
  private static Connection openConnection() throws SQLException {
    return TrinoConnections.connect(
        TRINO.getJdbcUrl(),
        "key",
        key -> Optional.of(TRINO.getUsername() + ":" + TRINO.getPassword()));
  }

  private static TrinoResourceRepository repository(TrinoMapping mapping) {
    return new TrinoResourceRepository(
        TRINO.getJdbcUrl(),
        mapping,
        "key",
        key -> Optional.of(TRINO.getUsername() + ":" + TRINO.getPassword()));
  }

  /**
   * Creates a table in the {@code memory} catalog that ships with the same image — the tpch
   * connector is read-only and has no uuid or time columns, and the memory connector keeps its data
   * in the coordinator's memory, which suits a test.
   */
  private static void createMemoryTable(String table, String columns, String... rows)
      throws SQLException {
    try (Connection connection = openConnection();
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS memory.default." + table);
      statement.execute("CREATE TABLE memory.default." + table + " (" + columns + ")");
      for (String row : rows) {
        statement.execute("INSERT INTO memory.default." + table + " VALUES (" + row + ")");
      }
    }
  }

  private Optional<Graph> find(TrinoResourceRepository repository, String localid) {
    return repository.findByResource(
        user,
        new SpResource("https://example.org", "/id", localid, "document", Map.of(), null),
        profile);
  }

  @Test
  void aDateIdColumnWithADeclaredCastAgainstARealTrino() {
    // The id column is the date orderdate of tpch.tiny.orders — a real date column, no DDL
    // needed. Trino does not implicitly compare a date column to a varchar parameter, so the
    // mapping declares the cast.
    TrinoResourceRepository repository =
        repository(
            new TrinoMapping(
                "tpch.tiny.orders",
                "https://example.org/id/{orderdate}",
                List.of(
                    new TrinoColumnMapping("orderkey", NS + "orderkey", XSD_INTEGER, null, false)),
                List.of(new TrinoIdColumnCast("orderdate", "date"))));

    assertThat(repository.selectSql())
        .isEqualTo(
            "SELECT orderdate, orderkey FROM tpch.tiny.orders WHERE orderdate = CAST(? AS date)");
    assertThat(repository.probeSql())
        .isEqualTo(
            "SELECT orderdate, orderkey FROM tpch.tiny.orders WHERE orderdate = CAST(NULL AS"
                + " date) AND 1 = 0");

    // Order 1 of the tpch tiny data is dated 1996-01-02; two orders share that date and merge
    // into one description.
    Optional<Graph> description = find(repository, "1996-01-02");

    assertThat(description).isPresent();
    IRI subject = rdf.createIRI("https://example.org/id/1996-01-02");
    assertThat(
            description
                .get()
                .contains(
                    subject,
                    rdf.createIRI(NS + "orderkey"),
                    rdf.createLiteral("1", rdf.createIRI(XSD_INTEGER))))
        .isTrue();
    assertThat(description.get().size()).isEqualTo(2);

    // An absent date, a malformed value, and a non-canonical form are not found; the filter
    // accepts only the zero-padded ISO form, deliberately stricter than Trino's own cast.
    assertThat(find(repository, "1900-01-01")).isEmpty();
    assertThat(find(repository, "not-a-date")).isEmpty();
    assertThat(find(repository, "1996-1-2")).isEmpty();

    // Without the declared cast the same lookup fails on a real Trino: a date column is not
    // implicitly compared to a varchar parameter (Cannot apply operator: date = varchar).
    TrinoResourceRepository withoutCast =
        repository(
            new TrinoMapping(
                "tpch.tiny.orders",
                "https://example.org/id/{orderdate}",
                List.of(
                    new TrinoColumnMapping(
                        "orderkey", NS + "orderkey", XSD_INTEGER, null, false))));
    assertThatThrownBy(() -> find(withoutCast, "1996-01-02")).isInstanceOf(SourceException.class);
  }

  @Test
  void aUuidIdColumnWithADeclaredCastAgainstARealTrino() throws SQLException {
    // The tpch tables have no uuid column, so the scenario creates one in the memory catalog.
    createMemoryTable(
        "t097_uuid",
        "id UUID, label VARCHAR",
        "UUID '12345678-1234-1234-1234-123456789abc', 'First'",
        "UUID 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee', 'Second'");
    TrinoResourceRepository repository =
        repository(
            new TrinoMapping(
                "memory.default.t097_uuid",
                "https://example.org/id/{id}",
                List.of(
                    new TrinoColumnMapping("id", NS + "id", null, null, false),
                    new TrinoColumnMapping("label", RDFS_LABEL, null, null, false)),
                List.of(new TrinoIdColumnCast("id", "uuid"))));

    assertThat(repository.selectSql())
        .isEqualTo("SELECT id, label FROM memory.default.t097_uuid WHERE id = CAST(? AS uuid)");

    Optional<Graph> description = find(repository, "12345678-1234-1234-1234-123456789abc");

    assertThat(description).isPresent();
    IRI subject = rdf.createIRI("https://example.org/id/12345678-1234-1234-1234-123456789abc");
    assertThat(
            description
                .get()
                .contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("First")))
        .isTrue();
    // The uuid column renders as its canonical lower-case text form.
    assertThat(
            description
                .get()
                .contains(
                    subject,
                    rdf.createIRI(NS + "id"),
                    rdf.createLiteral("12345678-1234-1234-1234-123456789abc")))
        .isTrue();

    // The cast folds case: the upper-case IRI aliases the same row, with the requested IRI as
    // subject — the same aliasing ADR 0104 accepts for numeric forms.
    Optional<Graph> upper = find(repository, "12345678-1234-1234-1234-123456789ABC");
    assertThat(upper).isPresent();
    assertThat(
            upper
                .get()
                .contains(
                    rdf.createIRI("https://example.org/id/12345678-1234-1234-1234-123456789ABC"),
                    rdf.createIRI(RDFS_LABEL),
                    rdf.createLiteral("First")))
        .isTrue();

    // An absent uuid and malformed values are not found; '1-1-1-1-1' parses with
    // java.util.UUID.fromString but Trino's cast rejects it, so the strict shape filter keeps it
    // a not-found instead of a query failure.
    assertThat(find(repository, "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")).isEmpty();
    assertThat(find(repository, "1-1-1-1-1")).isEmpty();
    assertThat(find(repository, "not-a-uuid")).isEmpty();
  }

  @Test
  void aTimeIdColumnWithADeclaredCastAgainstARealTrino() throws SQLException {
    createMemoryTable(
        "t097_time",
        "id TIME, label VARCHAR",
        "TIME '12:34:56.123', 'Fraction'",
        "TIME '00:00:00', 'Midnight'");
    TrinoResourceRepository repository =
        repository(
            new TrinoMapping(
                "memory.default.t097_time",
                "https://example.org/id/{id}",
                List.of(
                    new TrinoColumnMapping("id", NS + "id", null, null, false),
                    new TrinoColumnMapping("label", RDFS_LABEL, null, null, false)),
                List.of(new TrinoIdColumnCast("id", "time"))));

    assertThat(repository.selectSql())
        .isEqualTo("SELECT id, label FROM memory.default.t097_time WHERE id = CAST(? AS time)");

    // The fractional second is matched exactly — the typed setTime binding would drop the
    // fraction and answer not found (verified during development against this same Trino 484).
    Optional<Graph> description = find(repository, "12:34:56.123");

    assertThat(description).isPresent();
    IRI subject = rdf.createIRI("https://example.org/id/12:34:56.123");
    assertThat(
            description
                .get()
                .contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Fraction")))
        .isTrue();
    // Trino renders a time(3) column with three fractional digits.
    assertThat(
            description
                .get()
                .contains(subject, rdf.createIRI(NS + "id"), rdf.createLiteral("12:34:56.123")))
        .isTrue();

    // No aliasing onto other fractions: .000 and the bare seconds match no row.
    assertThat(find(repository, "12:34:56.000")).isEmpty();
    assertThat(find(repository, "12:34:56")).isEmpty();

    // Midnight answers; the HH:mm form casts to zero seconds and aliases it.
    assertThat(find(repository, "00:00:00")).isPresent();
    assertThat(find(repository, "00:00")).isPresent();

    // An absent time and malformed values are not found.
    assertThat(find(repository, "01:02:03")).isEmpty();
    assertThat(find(repository, "24:00:00")).isEmpty();
    assertThat(find(repository, "abc")).isEmpty();
  }

  @Test
  void anIncomparableTemporalCastFailsTheBootProbeAgainstARealTrino() throws SQLException {
    createMemoryTable("t097_probe", "vc VARCHAR, d DATE", "'hello', DATE '2024-01-15'");

    // A date cast on a varchar column: the mirrored probe comparison fails on a real Trino
    // (Cannot apply operator: varchar = date), so the construction fails instead of the first
    // request.
    assertThatThrownBy(
            () ->
                repository(
                    new TrinoMapping(
                        "memory.default.t097_probe",
                        "https://example.org/id/{vc}",
                        List.of(new TrinoColumnMapping("d", NS + "d", null, null, false)),
                        List.of(new TrinoIdColumnCast("vc", "date")))))
        .isInstanceOf(SourceException.class);

    // The same for a uuid cast on a varchar column (Cannot apply operator: varchar = uuid).
    assertThatThrownBy(
            () ->
                repository(
                    new TrinoMapping(
                        "memory.default.t097_probe",
                        "https://example.org/id/{vc}",
                        List.of(new TrinoColumnMapping("d", NS + "d", null, null, false)),
                        List.of(new TrinoIdColumnCast("vc", "uuid")))))
        .isInstanceOf(SourceException.class);
  }
}
