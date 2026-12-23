package be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.out.trino.TrinoMapping;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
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
}
