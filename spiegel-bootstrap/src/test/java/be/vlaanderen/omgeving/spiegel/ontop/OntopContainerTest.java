package be.vlaanderen.omgeving.spiegel.ontop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository.SparqlEndpointRepository;
import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository.SparqlQueryPort;
import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service.ConfigDrivenQueryCatalog;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.config.DataSourceProperties;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import be.vlaanderen.omgeving.spiegel.health.DataSourceHealthIndicator;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.Literal;
import org.apache.commons.rdf.api.RDF;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.health.contributor.Status;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Opt-in integration test of the Ontop route (feature 088, ADR 0116) against a real Ontop service
 * over a real PostgreSQL, both started through Testcontainers. The test is **skipped by default**:
 * it runs only when {@code -Dspiegel.test.ontop.testcontainers=true} is set, and even then only
 * when Docker is available (the {@link BeforeAll} assumption skips it otherwise), following the
 * opt-in convention of the PostgreSQL and Trino container tests. The default build never starts a
 * container and never pulls an image.
 *
 * <p>An Ontop source is an ordinary {@code kind: sparql} data source (ADR 0116, decision 1), so the
 * suite runs SPieGeL's shipped default description queries and representative {@code /sparql}
 * queries through the existing {@link SparqlEndpointRepository} and {@link SparqlQueryPort} — no
 * test-only back doors. The example R2RML mapping and the SQL seed are the test resources {@code
 * ontop/mapping.ttl} and {@code ontop/seed.sql}; the same files back the optional compose service.
 *
 * <p>The pinned images are {@code ontop/ontop:5.5.0} (the official Ontop image; verified digest
 * sha256:d19a2055b02812c8ecc0a00cca1733c1669c4143dfeb728acbfdff92b45e94d7) and {@code
 * postgres:16-alpine}, the same PostgreSQL image as the feature 046 container test. The Ontop image
 * bundles **no** JDBC driver (verified against the pinned image), so the PostgreSQL JDBC driver of
 * the test classpath — pinned at 42.7.15 by the feature 046 adapter module, which the bootstrap
 * depends on — is mounted into {@code /opt/ontop/jdbc}, which is on the Ontop classpath.
 *
 * <p>The containers have a manual lifecycle rather than {@code @Container} fields: the suite needs
 * two containers on one network with a deterministic start order, and class loading must never
 * touch Docker so the default build stays container-free.
 *
 * <p>The verdicts of this suite are recorded as the compatibility matrix of spec 088; a construct
 * Ontop refuses (the arbitrary-length property paths) is asserted as refused, never worked around.
 */
@EnabledIfSystemProperty(named = "spiegel.test.ontop.testcontainers", matches = "true")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OntopContainerTest {

  private static final String ONTOP_IMAGE = "ontop/ontop:5.5.0";
  private static final String POSTGRES_IMAGE = "postgres:16-alpine";

  private static final String NS = "https://example.org/ns/";
  private static final String RDF_TYPE = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String SKOS = "http://www.w3.org/2004/02/skos/core#";
  private static final String XSD_INTEGER = "http://www.w3.org/2001/XMLSchema#integer";
  private static final String CONCEPTS_GRAPH = "https://example.org/graph/concepts";

  private static final UserContext USER = UserContext.of("test", Set.of());
  private static final Duration GENEROUS_TIMEOUT = Duration.ofSeconds(30);
  private static final int MAX_RESULTS = 1000;

  /** A query over the slow view: every row sleeps 2 s in the database, so this takes ~4 s. */
  private static final String SLOW_QUERY = "SELECT ?s WHERE { ?s a <" + NS + "SlowCountry> }";

  private static Network network;
  private static PostgreSQLContainer postgres;
  private static GenericContainer<?> ontop;

  private final RDF rdf = new SimpleRDF();

  @BeforeAll
  static void startContainers() {
    Assumptions.assumeTrue(
        DockerClientFactory.instance().isDockerAvailable(),
        "Docker is not available: skipping the opt-in Ontop container test");
    network = Network.newNetwork();
    postgres =
        new PostgreSQLContainer(DockerImageName.parse(POSTGRES_IMAGE))
            .withNetwork(network)
            .withNetworkAliases("db")
            .withInitScript("ontop/seed.sql");
    postgres.start();
    ontop =
        new GenericContainer<>(DockerImageName.parse(ONTOP_IMAGE))
            .withNetwork(network)
            .withExposedPorts(8080)
            .withCopyToContainer(
                MountableFile.forClasspathResource("ontop/mapping.ttl"),
                "/opt/ontop/input/mapping.ttl")
            .withCopyToContainer(
                MountableFile.forHostPath(driverJar()), "/opt/ontop/jdbc/postgresql.jar")
            .withEnv("ONTOP_MAPPING_FILE", "/opt/ontop/input/mapping.ttl")
            .withEnv("ONTOP_DB_URL", "jdbc:postgresql://db:5432/" + postgres.getDatabaseName())
            .withEnv("ONTOP_DB_USER", postgres.getUsername())
            .withEnv("ONTOP_DB_PASSWORD", postgres.getPassword())
            .withEnv("ONTOP_DB_DRIVER", "org.postgresql.Driver")
            .withEnv("ONTOP_WAIT_FOR", "db:5432")
            .withEnv("ONTOP_WAIT_TIMEOUT", "90")
            .waitingFor(
                Wait.forLogMessage(".*Started OntopEndpointApplication.*", 1)
                    .withStartupTimeout(Duration.ofMinutes(3)));
    ontop.start();
  }

  @AfterAll
  static void stopContainers() {
    if (ontop != null) {
      ontop.stop();
    }
    if (postgres != null) {
      postgres.stop();
    }
    if (network != null) {
      network.close();
    }
  }

  /**
   * The PostgreSQL JDBC driver jar of the test classpath, mounted into the Ontop container: the
   * official image ships no JDBC driver (verified against ontop/ontop:5.5.0).
   */
  private static String driverJar() {
    try {
      return Path.of(
              org.postgresql.Driver.class
                  .getProtectionDomain()
                  .getCodeSource()
                  .getLocation()
                  .toURI())
          .toString();
    } catch (URISyntaxException e) {
      throw new IllegalStateException("Cannot locate the PostgreSQL JDBC driver jar", e);
    }
  }

  /** The SPARQL endpoint of the Ontop service, as a SPieGeL data source URL would point at it. */
  private static URI endpoint() {
    return URI.create("http://" + ontop.getHost() + ":" + ontop.getMappedPort(8080) + "/sparql");
  }

  /**
   * The repository of an Ontop source, wired like {@code ApplicationConfig.repositoryOf} wires a
   * {@code kind: sparql} source: the endpoint URL, the data source's timeout and the query catalog
   * that falls back to the shipped default queries.
   */
  private static SparqlEndpointRepository repository() {
    return new SparqlEndpointRepository(
        endpoint(), null, new ConfigDrivenQueryCatalog(Map.of()), GENEROUS_TIMEOUT);
  }

  /** The query port of a {@code /sparql} endpoint that names the Ontop source. */
  private static SparqlQueryPort queryPort() {
    return new SparqlQueryPort(endpoint(), null);
  }

  @Test
  @Order(1)
  void shippedDefaultDescriptionQueriesReturnTheMappedCountry() {
    Optional<Graph> description =
        repository()
            .findByResource(
                USER,
                new SpResource(
                    "https://example.org", "/id", "BE", "document", Map.of(), "test:/id"),
                new Profile("default"));

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    assertThat(graph.contains(subject, rdf.createIRI(RDF_TYPE), rdf.createIRI(NS + "Country")))
        .isTrue();
    assertThat(graph.contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Belgie")))
        .isTrue();
    assertThat(graph.contains(subject, rdf.createIRI(NS + "code"), rdf.createLiteral("BE")))
        .isTrue();
    assertThat(
            graph.contains(
                subject,
                rdf.createIRI(NS + "population"),
                rdf.createLiteral("11700000", rdf.createIRI(XSD_INTEGER))))
        .isTrue();
    // The three shipped default queries together yield exactly the four mapped triples: the
    // blank-node and label queries add nothing over this mapping.
    assertThat(graph.size()).isEqualTo(4);
  }

  @Test
  @Order(2)
  void anIriTheMappingDoesNotCoverYieldsNotFound() {
    assertThat(
            repository()
                .findByResource(
                    USER,
                    new SpResource(
                        "https://example.org", "/id", "XX", "document", Map.of(), "test:/id"),
                    new Profile("default")))
        .isEmpty();
  }

  @Test
  @Order(3)
  void selectAskConstructAndDescribePassThroughTheQueryPort() {
    SparqlQueryPort port = queryPort();

    QueryResult select =
        port.execute(
            USER,
            "SELECT ?label WHERE { <https://example.org/id/BE> <" + RDFS_LABEL + "> ?label }",
            GENEROUS_TIMEOUT,
            MAX_RESULTS);
    assertThat(select.form()).isEqualTo(QueryResult.Form.SELECT);
    assertThat(select.rows()).hasSize(1);
    assertThat(select.rows().get(0).get("label"))
        .isInstanceOfSatisfying(
            Literal.class, literal -> assertThat(literal.getLexicalForm()).isEqualTo("Belgie"));

    assertThat(
            port.execute(
                    USER,
                    "ASK { <https://example.org/id/BE> ?p ?o }",
                    GENEROUS_TIMEOUT,
                    MAX_RESULTS)
                .askResult())
        .isTrue();
    assertThat(
            port.execute(
                    USER,
                    "ASK { <https://example.org/id/XX> ?p ?o }",
                    GENEROUS_TIMEOUT,
                    MAX_RESULTS)
                .askResult())
        .isFalse();

    QueryResult construct =
        port.execute(
            USER,
            "CONSTRUCT { <https://example.org/id/BE> ?p ?o } WHERE { <https://example.org/id/BE>"
                + " ?p ?o }",
            GENEROUS_TIMEOUT,
            MAX_RESULTS);
    assertThat(construct.form()).isEqualTo(QueryResult.Form.CONSTRUCT);
    assertThat(construct.graph().size()).isEqualTo(4);

    QueryResult describe =
        port.execute(
            USER, "DESCRIBE <https://example.org/concept/LEAF>", GENEROUS_TIMEOUT, MAX_RESULTS);
    assertThat(describe.form()).isEqualTo(QueryResult.Form.DESCRIBE);
    assertThat(
            describe
                .graph()
                .contains(
                    rdf.createIRI("https://example.org/concept/LEAF"),
                    rdf.createIRI(SKOS + "broader"),
                    rdf.createIRI("https://example.org/concept/MID")))
        .isTrue();
  }

  @Test
  @Order(4)
  void namedGraphsAreExposedAndKeptOutOfTheDefaultGraph() {
    SparqlQueryPort port = queryPort();

    QueryResult inGraph =
        port.execute(
            USER,
            "PREFIX skos: <" + SKOS + "> SELECT ?g ?s WHERE { GRAPH ?g { ?s skos:prefLabel ?l } }",
            GENEROUS_TIMEOUT,
            MAX_RESULTS);
    assertThat(inGraph.rows()).hasSize(3);
    assertThat(inGraph.rows())
        .allSatisfy(
            row ->
                assertThat(row.get("g"))
                    .isInstanceOfSatisfying(
                        IRI.class,
                        iri -> assertThat(iri.getIRIString()).isEqualTo(CONCEPTS_GRAPH)));

    QueryResult defaultGraph =
        port.execute(
            USER,
            "PREFIX skos: <" + SKOS + "> SELECT ?s WHERE { ?s skos:prefLabel ?l }",
            GENEROUS_TIMEOUT,
            MAX_RESULTS);
    assertThat(defaultGraph.rows()).hasSize(3);
    assertThat(defaultGraph.rows())
        .allSatisfy(
            row ->
                assertThat(row.get("s"))
                    .isInstanceOfSatisfying(
                        IRI.class,
                        iri ->
                            assertThat(iri.getIRIString())
                                .startsWith("https://example.org/concept/")));
  }

  @Test
  @Order(5)
  void sequencePropertyPathsAnswerWhileArbitraryLengthPathsAreRefused() {
    SparqlQueryPort port = queryPort();

    // A fixed-length sequence path is translated to SQL and answered.
    QueryResult sequence =
        port.execute(
            USER,
            "PREFIX skos: <"
                + SKOS
                + "> SELECT ?l WHERE { <https://example.org/concept/LEAF>"
                + " skos:broader/skos:prefLabel ?l }",
            GENEROUS_TIMEOUT,
            MAX_RESULTS);
    assertThat(sequence.rows()).hasSize(1);
    assertThat(sequence.rows().get(0).get("l"))
        .isInstanceOfSatisfying(
            Literal.class,
            literal -> assertThat(literal.getLexicalForm()).isEqualTo("Middenconcept"));

    // The transitive closure of skos:broader (FR-HTML-05 hierarchies) is refused by Ontop
    // 5.5.0 ("Unsupported arbitrary length path"); SPieGeL maps the refusal onto the shared
    // SourceException. Recorded as NOT SUPPORTED in the spec 088 matrix: a tenant that needs
    // transitive hierarchies materialises instead (ADR 0009); SPieGeL does not rewrite the query.
    assertThatThrownBy(
            () ->
                port.execute(
                    USER,
                    "PREFIX skos: <"
                        + SKOS
                        + "> SELECT ?a WHERE { <https://example.org/concept/LEAF> skos:broader* ?a"
                        + " }",
                    GENEROUS_TIMEOUT,
                    MAX_RESULTS))
        .isInstanceOf(SourceException.class);
  }

  @Test
  @Order(6)
  void aSlowQueryIsStoppedAtTheDataSourceTimeout() {
    SparqlQueryPort port = queryPort();

    // With a generous timeout the slow query (~4 s of pg_sleep in the database) completes.
    QueryResult result = port.execute(USER, SLOW_QUERY, GENEROUS_TIMEOUT, MAX_RESULTS);
    assertThat(result.rows()).hasSize(2);

    // With the data source's timeout below the database time the query is stopped and the
    // failure maps onto the typed SourceTimeoutException of the shared contract (NFR-OPS-02).
    assertThatThrownBy(() -> port.execute(USER, SLOW_QUERY, Duration.ofMillis(500), MAX_RESULTS))
        .isInstanceOf(SourceTimeoutException.class);
  }

  @Test
  @Order(7)
  void theHealthProbeDetectsADownDatabaseBehindALiveOntopService() throws Exception {
    DataSourceProperties dataSource =
        new DataSourceProperties(
            "sparql",
            endpoint(),
            null,
            Duration.ofSeconds(10),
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
    DataSourceHealthIndicator indicator =
        new DataSourceHealthIndicator(
            new SpiegelProperties(Map.of("ontop", dataSource), Map.of(), List.of(), null, null));

    assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);

    // The database goes down while the Ontop service stays up: the ASK probe fails (Ontop answers
    // every query with SQL, so the probe really reaches the database) and the source is DOWN.
    postgres.stop();
    assertThat(indicator.health().getStatus()).isEqualTo(Status.DOWN);
    assertThat(indicator.health().getDetails()).containsEntry("ontop", "DOWN");

    // When the database returns, the probe recovers without restarting the Ontop service.
    postgres.start();
    boolean recovered = false;
    for (int attempt = 0; attempt < 60 && !recovered; attempt++) {
      Thread.sleep(1000);
      recovered = indicator.health().getStatus() == Status.UP;
    }
    assertThat(recovered).isTrue();
  }
}
