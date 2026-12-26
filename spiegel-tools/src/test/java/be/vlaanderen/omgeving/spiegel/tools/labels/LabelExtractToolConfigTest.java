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
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Config-enforcement tests for the product owner follow-up choice "Koppel aan bronconfiguratie"
 * (spec 094, AC-2.1): the tool resolves the source's <b>public</b> credential from the reviewed
 * data-source configuration — {@code level-credential-keys.PUBLIC} when present, otherwise the
 * source {@code credential-key} fallback, the runtime's exact semantics (FR-AC-03, ADR 0047) — and
 * rejects internal/level keys, unknown sources, missing public keys and malformed configuration
 * before any HTTP request.
 *
 * <p>Review turn 2, finding 2: every fixture carries the <b>actual stub endpoint URL</b>, so the
 * request endpoint matches the bound data source and no test sends source A's credentials to
 * endpoint B. Every test captures <b>all</b> requests (count and headers), so a rejection proves
 * zero requests went out and a success proves exactly one request with the expected header — no
 * anonymous retry.
 */
class LabelExtractToolConfigTest {

  private static final String SOURCE = "algemeen";
  private static final String PUBLIC_KEY = "algemeen-public";
  private static final String PUBLIC_SECRET = "public-user:public-pass";
  private static final String INTERNAL_KEY = "algemeen-internal";
  private static final String INTERNAL_SECRET = "internal-user:internal-pass";
  private static final String QUERY =
      "SELECT ?resource ?predicate ?label WHERE { ?resource ?predicate ?label } LIMIT 500";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String A = "https://data.algemeen.example.org/id/concept/A";

  @TempDir Path dir;

  private final List<HttpServer> servers = new CopyOnWriteArrayList<>();
  private final AtomicInteger requestsSeen = new AtomicInteger();
  private final List<String> authorizationHeaders = new CopyOnWriteArrayList<>();

  @AfterEach
  void stopServers() {
    servers.forEach(server -> server.stop(0));
  }

  private static String basicHeader(String secret) {
    return "Basic " + Base64.getEncoder().encodeToString(secret.getBytes(StandardCharsets.UTF_8));
  }

  private static String oneRowJson() {
    return "{\"head\":{\"vars\":[\"resource\",\"predicate\",\"label\"]},\"results\":{\"bindings\":["
        + "{\"resource\":{\"type\":\"uri\",\"value\":\""
        + A
        + "\"},"
        + "\"predicate\":{\"type\":\"uri\",\"value\":\""
        + RDFS_LABEL
        + "\"},"
        + "\"label\":{\"type\":\"literal\",\"xml:lang\":\"nl\",\"value\":\"Alpha\"}}]}}";
  }

  /** Starts a stub endpoint that captures every request's Authorization header and answers 200. */
  private URI stubEndpoint() throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/sparql",
        exchange -> {
          requestsSeen.incrementAndGet();
          authorizationHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
          exchange.getRequestBody().readAllBytes();
          byte[] response = oneRowJson().getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/sparql-results+json");
          exchange.sendResponseHeaders(200, response.length);
          exchange.getResponseBody().write(response);
          exchange.close();
        });
    server.start();
    servers.add(server);
    return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/sparql");
  }

  /** A fake secret store mapping the given keys to their secrets. */
  private static SecretResolver resolverFor(Map<String, String> secretsByKey) {
    return key -> Optional.ofNullable(secretsByKey.get(key));
  }

  private static String[] cliArgs(URI endpoint, Path query, Path out, Path config, String source) {
    return new String[] {
      "--endpoint", endpoint.toString(),
      "--query-file", query.toString(),
      "--out", out.toString(),
      "--config", config.toString(),
      "--source", source
    };
  }

  private Path writeQuery() throws IOException {
    Path query = dir.resolve("labels.rq");
    Files.writeString(query, QUERY);
    return query;
  }

  private int runCli(String[] args, SecretResolver resolver, ByteArrayOutputStream errBytes) {
    PrintStream o = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
    PrintStream e = new PrintStream(errBytes, true, StandardCharsets.UTF_8);
    return LabelExtractTool.run(args, o, e, resolver);
  }

  @Test
  void publicCredentialFromCredentialKeyFallbackSendsTheExpectedHeader() throws Exception {
    URI endpoint = stubEndpoint();
    Path config =
        ReviewedConfigFixtures.write(
            dir,
            "reviewed.yaml",
            ReviewedConfigFixtures.dataSourceYaml(SOURCE, endpoint, PUBLIC_KEY, Map.of()));
    Path query = writeQuery();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

    int code =
        runCli(
            cliArgs(endpoint, query, dir.resolve("out.ttl"), config, SOURCE),
            resolverFor(Map.of(PUBLIC_KEY, PUBLIC_SECRET)),
            errBytes);

    assertThat(code).isEqualTo(0);
    // The resolved public credential goes out as the exact expected Basic header, one request.
    assertThat(requestsSeen.get()).isEqualTo(1);
    assertThat(authorizationHeaders).containsExactly(basicHeader(PUBLIC_SECRET));
  }

  @Test
  void publicLevelKeyTakesPrecedenceOverTheCredentialKeyFallback() throws Exception {
    URI endpoint = stubEndpoint();
    String levelPublicKey = "algemeen-public-level";
    String levelPublicSecret = "level-public-user:level-public-pass";
    Path config =
        ReviewedConfigFixtures.write(
            dir,
            "reviewed.yaml",
            ReviewedConfigFixtures.dataSourceYaml(
                SOURCE,
                endpoint,
                PUBLIC_KEY,
                Map.of("PUBLIC", levelPublicKey, "INTERNAL", INTERNAL_KEY)));
    Path query = writeQuery();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

    int code =
        runCli(
            cliArgs(endpoint, query, dir.resolve("out.ttl"), config, SOURCE),
            resolverFor(
                Map.of(
                    PUBLIC_KEY, PUBLIC_SECRET,
                    levelPublicKey, levelPublicSecret,
                    INTERNAL_KEY, INTERNAL_SECRET)),
            errBytes);

    assertThat(code).isEqualTo(0);
    // level-credential-keys.PUBLIC wins over the credential-key fallback; the internal key is
    // never sent.
    assertThat(requestsSeen.get()).isEqualTo(1);
    assertThat(authorizationHeaders).containsExactly(basicHeader(levelPublicSecret));
    assertThat(authorizationHeaders)
        .doesNotContain(basicHeader(PUBLIC_SECRET), basicHeader(INTERNAL_SECRET));
  }

  @Test
  void anInternalKeyOfferedDirectlyIsRejectedWithZeroRequests() throws Exception {
    URI endpoint = stubEndpoint();
    Path config =
        ReviewedConfigFixtures.write(
            dir,
            "reviewed.yaml",
            ReviewedConfigFixtures.dataSourceYaml(
                SOURCE, endpoint, PUBLIC_KEY, Map.of("INTERNAL", INTERNAL_KEY)));
    Path query = writeQuery();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

    // The raw --credential-key offers the INTERNAL level key; the guard rejects it because it does
    // not match the resolved public key — before any HTTP request.
    String[] args =
        new String[] {
          "--endpoint", endpoint.toString(),
          "--query-file", query.toString(),
          "--out", dir.resolve("out.ttl").toString(),
          "--config", config.toString(),
          "--source", SOURCE,
          "--credential-key", INTERNAL_KEY
        };
    int code =
        runCli(
            args,
            resolverFor(Map.of(PUBLIC_KEY, PUBLIC_SECRET, INTERNAL_KEY, INTERNAL_SECRET)),
            errBytes);

    assertThat(code).isEqualTo(1);
    assertThat(errBytes.toString(StandardCharsets.UTF_8))
        .contains("does not match")
        .contains("internal or level key is rejected");
    assertThat(requestsSeen.get()).isEqualTo(0);
    assertThat(authorizationHeaders).isEmpty();
  }

  @Test
  void anUnknownSourceIsRejectedBeforeAnyHttpRequest() throws Exception {
    URI endpoint = stubEndpoint();
    Path config =
        ReviewedConfigFixtures.write(
            dir,
            "reviewed.yaml",
            ReviewedConfigFixtures.dataSourceYaml(SOURCE, endpoint, PUBLIC_KEY, Map.of()));
    Path query = writeQuery();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

    int code =
        runCli(
            cliArgs(endpoint, query, dir.resolve("out.ttl"), config, "no-such-source"),
            resolverFor(Map.of(PUBLIC_KEY, PUBLIC_SECRET)),
            errBytes);

    assertThat(code).isEqualTo(1);
    assertThat(errBytes.toString(StandardCharsets.UTF_8))
        .contains("no data source 'no-such-source'");
    assertThat(requestsSeen.get()).isEqualTo(0);
  }

  @Test
  void aSourceWithoutAPublicKeyIsRejectedBeforeAnyHttpRequest() throws Exception {
    URI endpoint = stubEndpoint();
    // Only an INTERNAL level key, no credential-key fallback and no PUBLIC level key.
    Path config =
        ReviewedConfigFixtures.write(
            dir,
            "reviewed.yaml",
            ReviewedConfigFixtures.dataSourceYaml(
                SOURCE, endpoint, null, Map.of("INTERNAL", INTERNAL_KEY)));
    Path query = writeQuery();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

    int code =
        runCli(
            cliArgs(endpoint, query, dir.resolve("out.ttl"), config, SOURCE),
            resolverFor(Map.of(INTERNAL_KEY, INTERNAL_SECRET)),
            errBytes);

    assertThat(code).isEqualTo(1);
    assertThat(errBytes.toString(StandardCharsets.UTF_8)).contains("no public credential key");
    assertThat(requestsSeen.get()).isEqualTo(0);
    assertThat(authorizationHeaders).isEmpty();
  }

  @Test
  void aMalformedConfigurationIsRejectedBeforeAnyHttpRequest() throws Exception {
    URI endpoint = stubEndpoint();
    Path config =
        ReviewedConfigFixtures.write(dir, "reviewed.yaml", "spiegel: [unclosed, \n\t bad yaml");
    Path query = writeQuery();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

    int code =
        runCli(
            cliArgs(endpoint, query, dir.resolve("out.ttl"), config, SOURCE),
            resolverFor(Map.of(PUBLIC_KEY, PUBLIC_SECRET)),
            errBytes);

    assertThat(code).isEqualTo(1);
    assertThat(errBytes.toString(StandardCharsets.UTF_8)).contains("could not be read");
    assertThat(requestsSeen.get()).isEqualTo(0);
  }

  @Test
  void theCliRequiresTheReviewedConfigurationAndSource() throws Exception {
    URI endpoint = stubEndpoint();
    Path query = writeQuery();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

    // No --config/--source: a raw key alone is no longer trusted.
    int code =
        runCli(
            new String[] {
              "--endpoint", endpoint.toString(),
              "--query-file", query.toString(),
              "--out", dir.resolve("out.ttl").toString(),
              "--credential-key", PUBLIC_KEY
            },
            resolverFor(Map.of(PUBLIC_KEY, PUBLIC_SECRET)),
            errBytes);

    assertThat(code).isEqualTo(1);
    assertThat(errBytes.toString(StandardCharsets.UTF_8)).contains("--config is required");
    assertThat(requestsSeen.get()).isEqualTo(0);
  }

  @Test
  void theSourceConfigurationResolvesPublicKeysWithRuntimeSemantics() throws Exception {
    URI url = URI.create("https://example.org/sparql");
    Path config =
        ReviewedConfigFixtures.write(
            dir,
            "reviewed.yaml",
            ReviewedConfigFixtures.dataSourceYaml(
                SOURCE, url, PUBLIC_KEY, Map.of("INTERNAL", INTERNAL_KEY)));
    SourceConfiguration configuration = SourceConfiguration.load(config);

    // credential-key fallback when no PUBLIC level key is configured.
    assertThat(configuration.publicCredentialKey(SOURCE)).isEqualTo(PUBLIC_KEY);
    // Unknown source is rejected.
    assertThatThrownBy(() -> configuration.publicCredentialKey("no-such-source"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("no data source");
  }
}
