package be.vlaanderen.omgeving.spiegel.health;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.config.DataSourceProperties;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

/**
 * NFR-OPS-04: the health indicator really checks every configured data source — a SPARQL endpoint
 * that answers {@code ASK} makes it {@code UP}, an unreachable one makes it {@code DOWN} with the
 * source named in the details.
 */
class DataSourceHealthIndicatorTest {

  private HttpServer server;

  @AfterEach
  void stopServer() {
    if (server != null) {
      server.stop(0);
    }
  }

  private SpiegelProperties properties(URI url) {
    return new SpiegelProperties(
        Map.of(
            "store",
            new DataSourceProperties("sparql", url, null, Duration.ofSeconds(10), null, null)),
        Map.of(),
        java.util.List.of(),
        null);
  }

  @Test
  void upWhenTheSparqlEndpointAnswers() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/sparql",
        exchange -> {
          byte[] body = "{\"head\":{},\"boolean\":true}".getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/sparql-results+json");
          exchange.sendResponseHeaders(200, body.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          }
        });
    server.start();
    URI url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/sparql");

    Health health = new DataSourceHealthIndicator(properties(url)).health();

    assertThat(health.getStatus()).isEqualTo(Status.UP);
    assertThat(health.getDetails()).containsEntry("store", "UP");
  }

  @Test
  void downWhenTheSparqlEndpointDoesNotAnswer() {
    // Nothing listens on this port.
    URI url = URI.create("http://127.0.0.1:1/sparql");

    Health health = new DataSourceHealthIndicator(properties(url)).health();

    assertThat(health.getStatus()).isEqualTo(Status.DOWN);
    assertThat(health.getDetails()).containsEntry("store", "DOWN");
  }

  private SpiegelProperties csvProperties(URI url) {
    return new SpiegelProperties(
        Map.of("store", new DataSourceProperties("csv", url, null, null, null, null)),
        Map.of(),
        java.util.List.of(),
        null);
  }

  @Test
  void upWhenTheCsvFileIsReadable(@TempDir java.nio.file.Path dir) throws Exception {
    java.nio.file.Path csv = dir.resolve("store.csv");
    java.nio.file.Files.writeString(csv, "code,name\nBE,Belgie\n");

    Health health = new DataSourceHealthIndicator(csvProperties(csv.toUri())).health();

    assertThat(health.getStatus()).isEqualTo(Status.UP);
    assertThat(health.getDetails()).containsEntry("store", "UP");
  }

  @Test
  void downWhenTheCsvFileIsMissing(@TempDir java.nio.file.Path dir) {
    URI url = dir.resolve("missing.csv").toUri();

    Health health = new DataSourceHealthIndicator(csvProperties(url)).health();

    assertThat(health.getStatus()).isEqualTo(Status.DOWN);
    assertThat(health.getDetails()).containsEntry("store", "DOWN");
  }
}
