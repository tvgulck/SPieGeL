package be.vlaanderen.omgeving.spiegel.tools.labels;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Review turn 1, finding 1: every runtime query/setup failure of the extraction is sanitized. The
 * report names only the endpoint and, for an HTTP response, its numeric status; the raw exception,
 * its message and its cause are never attached, because Jena exception messages can embed the
 * server's response body and no credential material may reach a report or a stack trace. Resolver,
 * builder and header setup sit inside the guarded path, and no unchecked failure escapes the
 * command line.
 *
 * <p>Every refusal body below deliberately carries the username, the password, the raw base64 of
 * the credentials and an independent body marker; the tests assert the absence of all of them from
 * the exception message, the cause chain, the stack trace, stdout and stderr. Request capture
 * proves each invocation sends exactly one request — no anonymous retry after a refusal.
 */
class LabelExtractorFailureSanitizationTest {

  private static final String KEY = "source-public";
  private static final String SOURCE = "algemeen";
  private static final String SECRET = "public-user:public-pass";
  private static final String EXPECTED_HEADER =
      "Basic "
          + java.util.Base64.getEncoder().encodeToString(SECRET.getBytes(StandardCharsets.UTF_8));
  private static final String QUERY =
      "SELECT ?resource ?predicate ?label WHERE { ?resource ?predicate ?label } LIMIT 500";

  @TempDir Path dir;

  private HttpServer server;
  private final AtomicInteger requestsSeen = new AtomicInteger();
  private final List<String> authorizationHeaders = new CopyOnWriteArrayList<>();

  @AfterEach
  void stopServer() {
    if (server != null) {
      server.stop(0);
    }
  }

  /**
   * Starts a stub endpoint that records every request's {@code Authorization} header and answers
   * with the given status and a body full of leak markers (a malformed body for status 200).
   */
  private URI stubEndpoint(int status, String bodyMarker) throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/sparql",
        exchange -> {
          requestsSeen.incrementAndGet();
          authorizationHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
          exchange.getRequestBody().readAllBytes();
          byte[] response =
              (bodyMarker + " " + SECRET + " " + FailureReports.markers(SECRET).get(1))
                  .getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/sparql-results+json");
          exchange.sendResponseHeaders(status, response.length);
          exchange.getResponseBody().write(response);
          exchange.close();
        });
    server.start();
    return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/sparql");
  }

  private static SecretResolver resolverReturning(String secret) {
    return key -> KEY.equals(key) ? Optional.of(secret) : Optional.empty();
  }

  private static LabelExtractor.Options options(URI endpoint, Path out) {
    return new LabelExtractor.Options(
        endpoint,
        QUERY,
        out,
        10_000,
        "algemeen",
        endpoint,
        LabelExtractor.DEFAULT_LANGUAGES,
        LabelExtractor.DEFAULT_TIMEOUT,
        KEY);
  }

  @Test
  void aBadRequestFailureIsSanitizedEverywhere() throws Exception {
    assertFailureIsSanitized(400, "BODY-MARKER-400");
  }

  @Test
  void anUnauthorizedFailureIsSanitizedEverywhere() throws Exception {
    assertFailureIsSanitized(401, "BODY-MARKER-401");
  }

  @Test
  void aForbiddenFailureIsSanitizedEverywhere() throws Exception {
    assertFailureIsSanitized(403, "BODY-MARKER-403");
  }

  @Test
  void aServerErrorFailureIsSanitizedEverywhere() throws Exception {
    assertFailureIsSanitized(500, "BODY-MARKER-500");
  }

  @Test
  void aMalformedSuccessBodyIsSanitizedEverywhere() throws Exception {
    assertFailureIsSanitized(200, "BODY-MARKER-MALFORMED");
  }

  /**
   * Runs one refusal through the extractor and through the CLI and asserts: a checked, sanitized
   * failure whose message names the endpoint and the numeric HTTP status (for an HTTP refusal); no
   * raw cause; no marker in message, cause chain, stack trace, stdout or stderr; the previous
   * extract untouched; and exactly one request per invocation with the credentials really sent — no
   * anonymous retry.
   */
  private void assertFailureIsSanitized(int status, String bodyMarker) throws Exception {
    URI endpoint = stubEndpoint(status, bodyMarker);
    Path out = dir.resolve("labels-" + status + ".ttl");
    Files.writeString(out, "previous extract\n");

    assertThatThrownBy(
            () ->
                LabelExtractor.run(
                    options(endpoint, out), Clock.systemUTC(), resolverReturning(SECRET)))
        .isInstanceOf(ExtractFailedException.class)
        .satisfies(
            failure -> {
              ExtractFailedException extractFailure = (ExtractFailedException) failure;
              assertThat(extractFailure.getCause()).isNull();
              assertThat(extractFailure.getMessage()).contains(endpoint.toString());
              if (status != 200) {
                assertThat(extractFailure.getMessage()).contains("HTTP " + status);
              }
              FailureReports.assertSanitized(extractFailure, SECRET, bodyMarker);
            });
    assertThat(requestsSeen.get()).isEqualTo(1);
    assertThat(Files.readString(out)).isEqualTo("previous extract\n");

    Path query = dir.resolve("labels-" + status + ".rq");
    Files.writeString(query, QUERY);
    ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    PrintStream o = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
    PrintStream e = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

    Path config = ReviewedConfigFixtures.writePublicKeyConfig(dir, SOURCE, endpoint, KEY);
    int code =
        LabelExtractTool.run(
            ReviewedConfigFixtures.withConfig(
                new String[] {
                  "--endpoint", endpoint.toString(),
                  "--query-file", query.toString(),
                  "--out", out.toString(),
                  "--credential-key", KEY
                },
                config,
                SOURCE),
            o,
            e,
            resolverReturning(SECRET));

    assertThat(code).isEqualTo(2);
    FailureReports.assertSanitizedReport(
        outBytes.toString(StandardCharsets.UTF_8) + errBytes.toString(StandardCharsets.UTF_8),
        SECRET,
        bodyMarker);
    // One request per invocation, each carrying the credentials: no anonymous retry after the
    // refusal.
    assertThat(requestsSeen.get()).isEqualTo(2);
    assertThat(authorizationHeaders).containsExactly(EXPECTED_HEADER, EXPECTED_HEADER);
    assertThat(Files.readString(out)).isEqualTo("previous extract\n");
  }

  @Test
  void aResolverFailureIsGuardedAndNeverEscapesTheCli() throws Exception {
    URI endpoint = stubEndpoint(200, "BODY-MARKER-UNREACHED");
    Path out = dir.resolve("labels.ttl");
    SecretResolver broken =
        key -> {
          throw new IllegalStateException("resolver boom " + SECRET);
        };

    assertThatThrownBy(() -> LabelExtractor.run(options(endpoint, out), Clock.systemUTC(), broken))
        .isInstanceOf(ExtractFailedException.class)
        .satisfies(
            failure -> {
              assertThat(failure.getCause()).isNull();
              FailureReports.assertSanitized(failure, SECRET, "resolver boom");
            });
    assertThat(requestsSeen.get()).isEqualTo(0);

    Path query = dir.resolve("labels.rq");
    Files.writeString(query, QUERY);
    ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    PrintStream o = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
    PrintStream e = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

    Path config = ReviewedConfigFixtures.writePublicKeyConfig(dir, SOURCE, endpoint, KEY);
    int code =
        LabelExtractTool.run(
            ReviewedConfigFixtures.withConfig(
                new String[] {
                  "--endpoint", endpoint.toString(),
                  "--query-file", query.toString(),
                  "--out", out.toString(),
                  "--credential-key", KEY
                },
                config,
                SOURCE),
            o,
            e,
            broken);

    // No unchecked failure escapes the command line; the report is generic and carries no marker.
    assertThat(code).isEqualTo(2);
    FailureReports.assertSanitizedReport(
        outBytes.toString(StandardCharsets.UTF_8) + errBytes.toString(StandardCharsets.UTF_8),
        SECRET,
        "resolver boom");
    assertThat(requestsSeen.get()).isEqualTo(0);
  }

  @Test
  void aSetupFailureIsGuardedAndSanitized() {
    // A null endpoint breaks the query setup itself; the failure must surface as a checked,
    // sanitized ExtractFailedException, not as an unchecked exception escaping the tool.
    Path out = dir.resolve("labels.ttl");
    LabelExtractor.Options options =
        new LabelExtractor.Options(
            null,
            QUERY,
            out,
            10_000,
            "algemeen",
            null,
            LabelExtractor.DEFAULT_LANGUAGES,
            LabelExtractor.DEFAULT_TIMEOUT,
            KEY);

    assertThatThrownBy(
            () -> LabelExtractor.run(options, Clock.systemUTC(), resolverReturning(SECRET)))
        .isInstanceOf(ExtractFailedException.class)
        .satisfies(
            failure -> {
              assertThat(failure.getCause()).isNull();
              FailureReports.assertSanitized(failure, SECRET);
            });
  }
}
