package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service.QueryCatalog;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceTimeoutException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.QuerySolutionMap;
import org.apache.jena.query.Syntax;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Verifies that {@link SparqlEndpointRepository} reports failures of the SPARQL endpoint as the
 * typed exceptions of the shared contract (FR-4, AC-4.2 and AC-4.3).
 */
class SparqlEndpointRepositoryTest {

  private static final String CONSTRUCT_QUERY = "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o }";

  private HttpServer hangingServer;

  @AfterEach
  void stopHangingServer() {
    if (hangingServer != null) {
      hangingServer.stop(0);
      hangingServer = null;
    }
  }

  private static QueryCatalog catalogReturningConstructQuery() {
    return (resource, profile) -> List.of(CONSTRUCT_QUERY);
  }

  private static SparqlEndpointRepository repository(URI endpoint, Duration timeout) {
    return new SparqlEndpointRepository(endpoint, null, catalogReturningConstructQuery(), timeout);
  }

  private static Query constructQuery() {
    return QueryFactory.create(CONSTRUCT_QUERY, Syntax.syntaxARQ);
  }

  @Test
  void refusedConnectionIsReportedAsSourceException() throws IOException {
    int closedPort;
    try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      closedPort = socket.getLocalPort();
    }
    // The socket is closed again, so connecting to this port on 127.0.0.1 is refused.
    SparqlEndpointRepository repository =
        repository(
            URI.create("http://127.0.0.1:" + closedPort + "/sparql"), Duration.ofSeconds(10));

    assertThatThrownBy(
            () -> repository.executeConstructQuery(constructQuery(), new QuerySolutionMap()))
        .isInstanceOf(SourceException.class)
        .isNotInstanceOf(SourceTimeoutException.class)
        .hasMessage("The SPARQL endpoint could not be queried.")
        .hasCauseInstanceOf(Exception.class);
  }

  @Test
  void endpointThatDoesNotAnswerWithinTheTimeoutIsReportedAsSourceTimeoutException()
      throws IOException {
    hangingServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    hangingServer.createContext(
        "/sparql",
        exchange -> {
          try {
            // Answers far too late for the configured time-out of 100 ms.
            Thread.sleep(Duration.ofSeconds(5).toMillis());
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          exchange.sendResponseHeaders(200, -1);
          exchange.close();
        });
    hangingServer.start();
    URI endpoint =
        URI.create("http://127.0.0.1:" + hangingServer.getAddress().getPort() + "/sparql");
    SparqlEndpointRepository repository = repository(endpoint, Duration.ofMillis(100));

    assertThatThrownBy(
            () -> repository.executeConstructQuery(constructQuery(), new QuerySolutionMap()))
        .isInstanceOf(SourceTimeoutException.class)
        .hasMessage("The SPARQL endpoint did not answer within the configured time-out.");
  }
}
