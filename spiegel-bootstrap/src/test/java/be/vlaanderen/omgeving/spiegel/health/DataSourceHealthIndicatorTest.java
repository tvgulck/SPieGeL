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
            new DataSourceProperties(
                "sparql",
                url,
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
                null)),
        Map.of(),
        java.util.List.of(),
        null,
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
        Map.of(
            "store",
            new DataSourceProperties(
                "csv", url, null, null, null, null, null, null, null, null, null, null, null, null,
                null)),
        Map.of(),
        java.util.List.of(),
        null,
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

  private SpiegelProperties jsonProperties(URI url, String rowsPointer) {
    DataSourceProperties.JsonMapping mapping =
        new DataSourceProperties.JsonMapping(
            rowsPointer, "https://example.org/id/{/code}", java.util.List.of());
    return new SpiegelProperties(
        Map.of(
            "store",
            new DataSourceProperties(
                "json", url, null, null, null, null, mapping, null, null, null, null, null, null,
                null, null)),
        Map.of(),
        java.util.List.of(),
        null,
        null);
  }

  @Test
  void upWhenTheJsonFileIsReadable(@TempDir java.nio.file.Path dir) throws Exception {
    java.nio.file.Path json = dir.resolve("store.json");
    java.nio.file.Files.writeString(json, "{\"items\":[{\"code\":\"BE\"}]}");

    Health health = new DataSourceHealthIndicator(jsonProperties(json.toUri(), "/items")).health();

    assertThat(health.getStatus()).isEqualTo(Status.UP);
    assertThat(health.getDetails()).containsEntry("store", "UP");
  }

  @Test
  void downWhenTheJsonFileIsMissing(@TempDir java.nio.file.Path dir) {
    URI url = dir.resolve("missing.json").toUri();

    Health health = new DataSourceHealthIndicator(jsonProperties(url, "/items")).health();

    assertThat(health.getStatus()).isEqualTo(Status.DOWN);
    assertThat(health.getDetails()).containsEntry("store", "DOWN");
  }

  @Test
  void downWhenTheJsonRowsPointerDoesNotPointToAnArray(@TempDir java.nio.file.Path dir)
      throws Exception {
    java.nio.file.Path json = dir.resolve("store.json");
    java.nio.file.Files.writeString(json, "{\"items\":[{\"code\":\"BE\"}]}");

    Health health =
        new DataSourceHealthIndicator(jsonProperties(json.toUri(), "/nonexistent")).health();

    assertThat(health.getStatus()).isEqualTo(Status.DOWN);
    assertThat(health.getDetails()).containsEntry("store", "DOWN");
  }

  private SpiegelProperties postgresqlProperties(URI url) {
    return new SpiegelProperties(
        Map.of(
            "store",
            new DataSourceProperties(
                "postgresql",
                url,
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
                null,
                null,
                null)),
        Map.of(),
        java.util.List.of(),
        null,
        null);
  }

  @Test
  void upWhenThePostgresqlDatabaseAnswers() throws Exception {
    // H2 in-memory in PostgreSQL compatibility mode stands in for a real PostgreSQL.
    String url = "jdbc:h2:mem:health;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
    try (java.sql.Connection connection = java.sql.DriverManager.getConnection(url);
        java.sql.Statement statement = connection.createStatement()) {
      statement.execute("CREATE TABLE countries (code VARCHAR(10))");
    }

    Health health = new DataSourceHealthIndicator(postgresqlProperties(URI.create(url))).health();

    assertThat(health.getStatus()).isEqualTo(Status.UP);
    assertThat(health.getDetails()).containsEntry("store", "UP");
  }

  @Test
  void downWhenThePostgresqlDatabaseDoesNotAnswer() {
    // Nothing listens on this port.
    URI url = URI.create("jdbc:postgresql://127.0.0.1:1/nope");

    Health health = new DataSourceHealthIndicator(postgresqlProperties(url)).health();

    assertThat(health.getStatus()).isEqualTo(Status.DOWN);
    assertThat(health.getDetails()).containsEntry("store", "DOWN");
  }

  private SpiegelProperties trinoProperties(URI url) {
    return new SpiegelProperties(
        Map.of(
            "store",
            new DataSourceProperties(
                "trino", url, null, null, null, null, null, null, null, null, null, null, null,
                null, null)),
        Map.of(),
        java.util.List.of(),
        null,
        null);
  }

  @Test
  void upWhenTheTrinoDatabaseAnswers() {
    // H2 in-memory stands in for a real Trino: the health probe is plain JDBC (SELECT 1), and the
    // lookup SQL of the repository is standard SQL. H2 has no Trino compatibility mode.
    String url = "jdbc:h2:mem:trinohealth;DB_CLOSE_DELAY=-1";

    Health health = new DataSourceHealthIndicator(trinoProperties(URI.create(url))).health();

    assertThat(health.getStatus()).isEqualTo(Status.UP);
    assertThat(health.getDetails()).containsEntry("store", "UP");
  }

  @Test
  void downWhenTheTrinoDatabaseDoesNotAnswer() {
    // Nothing listens on this port; the Trino driver connects lazily, so the probe query is what
    // fails with an SQLException.
    URI url = URI.create("jdbc:trino://127.0.0.1:1/nope");

    Health health = new DataSourceHealthIndicator(trinoProperties(url)).health();

    assertThat(health.getStatus()).isEqualTo(Status.DOWN);
    assertThat(health.getDetails()).containsEntry("store", "DOWN");
  }

  private SpiegelProperties xmlProperties(URI url, String rowsXpath) {
    DataSourceProperties.XmlMapping mapping =
        new DataSourceProperties.XmlMapping(
            rowsXpath, "https://example.org/id/{code}", java.util.List.of());
    return new SpiegelProperties(
        Map.of(
            "store",
            new DataSourceProperties(
                "xml", url, null, null, null, null, null, null, null, null, mapping, null, null,
                null, null)),
        Map.of(),
        java.util.List.of(),
        null,
        null);
  }

  @Test
  void upWhenTheXmlFileIsReadable(@TempDir java.nio.file.Path dir) throws Exception {
    java.nio.file.Path xml = dir.resolve("store.xml");
    java.nio.file.Files.writeString(
        xml, "<countries><country><code>BE</code></country></countries>");

    Health health =
        new DataSourceHealthIndicator(xmlProperties(xml.toUri(), "/countries/country")).health();

    assertThat(health.getStatus()).isEqualTo(Status.UP);
    assertThat(health.getDetails()).containsEntry("store", "UP");
  }

  @Test
  void downWhenTheXmlFileIsMissing(@TempDir java.nio.file.Path dir) {
    URI url = dir.resolve("missing.xml").toUri();

    Health health =
        new DataSourceHealthIndicator(xmlProperties(url, "/countries/country")).health();

    assertThat(health.getStatus()).isEqualTo(Status.DOWN);
    assertThat(health.getDetails()).containsEntry("store", "DOWN");
  }

  @Test
  void downWhenTheXmlRowsXPathSelectsNothing(@TempDir java.nio.file.Path dir) throws Exception {
    java.nio.file.Path xml = dir.resolve("store.xml");
    java.nio.file.Files.writeString(
        xml, "<countries><country><code>BE</code></country></countries>");

    Health health =
        new DataSourceHealthIndicator(xmlProperties(xml.toUri(), "/nonexistent")).health();

    assertThat(health.getStatus()).isEqualTo(Status.DOWN);
    assertThat(health.getDetails()).containsEntry("store", "DOWN");
  }
}
