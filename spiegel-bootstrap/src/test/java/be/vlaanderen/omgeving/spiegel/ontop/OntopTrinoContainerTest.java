package be.vlaanderen.omgeving.spiegel.ontop;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository.SparqlQueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;
import org.apache.commons.rdf.api.Literal;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.trino.TrinoContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Opt-in integration test of the Ontop route over **Trino** (feature 088, AC-2.6; ADR 0009 names
 * PostgreSQL and Trino). Same opt-in convention as {@link OntopContainerTest}: the test runs only
 * when {@code -Dspiegel.test.ontop.testcontainers=true} is set and Docker is available; the default
 * build never starts a container.
 *
 * <p>The pinned images are {@code ontop/ontop:5.5.0} and {@code trinodb/trino:484} (the same Trino
 * image as the feature 049 container test), whose read-only {@code tpch} connector ships the {@code
 * tpch.tiny.nation} table that the example mapping {@code ontop/mapping-trino.ttl} exposes. The
 * Trino JDBC driver of the test classpath — pinned at 484 by the feature 049 adapter module, which
 * the bootstrap depends on — is mounted into {@code /opt/ontop/jdbc}, because the official Ontop
 * image bundles no JDBC driver.
 *
 * <p>Two connection details were verified against the pinned combination and are pinned here: the
 * JDBC URL must name catalog **and** schema ({@code jdbc:trino://trino:8080/tpch/tiny}), otherwise
 * Ontop cannot obtain the default schema; and no password may be set, because the Trino JDBC driver
 * refuses username/password authentication without TLS while the default Trino image has no
 * authentication at all.
 */
@EnabledIfSystemProperty(named = "spiegel.test.ontop.testcontainers", matches = "true")
class OntopTrinoContainerTest {

  private static final String ONTOP_IMAGE = "ontop/ontop:5.5.0";
  private static final String TRINO_IMAGE = "trinodb/trino:484";

  private static final String NS = "https://example.org/ns/";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";

  private static final UserContext USER = UserContext.of("test", Set.of());
  private static final Duration TIMEOUT = Duration.ofSeconds(60);
  private static final int MAX_RESULTS = 1000;

  private static Network network;
  private static TrinoContainer trino;
  private static GenericContainer<?> ontop;

  @BeforeAll
  static void startContainers() {
    Assumptions.assumeTrue(
        DockerClientFactory.instance().isDockerAvailable(),
        "Docker is not available: skipping the opt-in Ontop-over-Trino container test");
    network = Network.newNetwork();
    trino =
        new TrinoContainer(DockerImageName.parse(TRINO_IMAGE))
            .withDatabaseName("tpch")
            .withNetwork(network)
            .withNetworkAliases("trino");
    trino.start();
    ontop =
        new GenericContainer<>(DockerImageName.parse(ONTOP_IMAGE))
            .withNetwork(network)
            .withExposedPorts(8080)
            .withCopyToContainer(
                MountableFile.forClasspathResource("ontop/mapping-trino.ttl"),
                "/opt/ontop/input/mapping.ttl")
            .withCopyToContainer(
                MountableFile.forHostPath(driverJar()), "/opt/ontop/jdbc/trino-jdbc.jar")
            .withEnv("ONTOP_MAPPING_FILE", "/opt/ontop/input/mapping.ttl")
            .withEnv("ONTOP_DB_URL", "jdbc:trino://trino:8080/tpch/tiny")
            .withEnv("ONTOP_DB_USER", "spiegel")
            // Deliberately no ONTOP_DB_PASSWORD: the Trino JDBC driver requires TLS as soon as a
            // password is set, and the default Trino image has no authentication (verified
            // against the pinned combination).
            .withEnv("ONTOP_DB_DRIVER", "io.trino.jdbc.TrinoDriver")
            .withEnv("ONTOP_WAIT_FOR", "trino:8080")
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
    if (trino != null) {
      trino.stop();
    }
    if (network != null) {
      network.close();
    }
  }

  /** The Trino JDBC driver jar of the test classpath, mounted into the Ontop container. */
  private static String driverJar() {
    try {
      return Path.of(
              io.trino.jdbc.TrinoDriver.class
                  .getProtectionDomain()
                  .getCodeSource()
                  .getLocation()
                  .toURI())
          .toString();
    } catch (URISyntaxException e) {
      throw new IllegalStateException("Cannot locate the Trino JDBC driver jar", e);
    }
  }

  private static URI endpoint() {
    return URI.create("http://" + ontop.getHost() + ":" + ontop.getMappedPort(8080) + "/sparql");
  }

  @Test
  void selectAndAskOverTrinoAnswerThroughTheQueryPort() {
    SparqlQueryPort port = new SparqlQueryPort(endpoint(), null);

    QueryResult select =
        port.execute(
            USER,
            "SELECT ?s ?label WHERE { ?s a <"
                + NS
                + "Nation> ; <"
                + RDFS_LABEL
                + "> ?label } LIMIT 5",
            TIMEOUT,
            MAX_RESULTS);
    assertThat(select.form()).isEqualTo(QueryResult.Form.SELECT);
    assertThat(select.rows()).hasSize(5);
    assertThat(select.rows().get(0).get("label"))
        .isInstanceOfSatisfying(
            Literal.class, literal -> assertThat(literal.getLexicalForm()).isEqualTo("ALGERIA"));

    assertThat(
            port.execute(USER, "ASK { ?s a <" + NS + "Nation> }", TIMEOUT, MAX_RESULTS).askResult())
        .isTrue();
  }
}
