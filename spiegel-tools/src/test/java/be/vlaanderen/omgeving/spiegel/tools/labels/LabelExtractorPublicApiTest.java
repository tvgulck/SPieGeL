package be.vlaanderen.omgeving.spiegel.tools.labels;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Public-API enforcement tests (review turn 2, findings 1-3): configuration is enforced inside
 * {@link LabelExtractor}, not only in the command line. The raw-key public entries {@code
 * run(Options)} and {@code run(Options, Clock)} fail closed before any HTTP request; the
 * config-aware entry {@code run(configFile, source, options, clock, secrets)} loads and validates
 * the reviewed source, resolves the PUBLIC credential, checks the optional guard and the endpoint
 * against the bound data source URL, and only then fetches.
 *
 * <p>Every test captures <b>all</b> requests, so a rejection proves zero HTTP requests went out.
 */
class LabelExtractorPublicApiTest {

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

  private URI stubEndpoint() throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/sparql",
        exchange -> {
          requestsSeen.incrementAndGet();
          authorizationHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
          exchange.getRequestBody().readAllBytes();
          byte[] response =
              ("{\"head\":{\"vars\":[\"resource\",\"predicate\",\"label\"]},\"results\":{\"bindings\":["
                      + "{\"resource\":{\"type\":\"uri\",\"value\":\""
                      + A
                      + "\"},"
                      + "\"predicate\":{\"type\":\"uri\",\"value\":\""
                      + RDFS_LABEL
                      + "\"},\"label\":{\"type\":\"literal\",\"xml:lang\":\"nl\",\"value\":\"Alpha\"}}]}}")
                  .getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/sparql-results+json");
          exchange.sendResponseHeaders(200, response.length);
          exchange.getResponseBody().write(response);
          exchange.close();
        });
    server.start();
    servers.add(server);
    return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/sparql");
  }

  private static SecretResolver resolverFor(Map<String, String> secretsByKey) {
    return key -> Optional.ofNullable(secretsByKey.get(key));
  }

  private static LabelExtractor.Options options(URI endpoint, Path out, String credentialKey) {
    return new LabelExtractor.Options(
        endpoint,
        QUERY,
        out,
        10_000,
        SOURCE,
        endpoint,
        LabelExtractor.DEFAULT_LANGUAGES,
        LabelExtractor.DEFAULT_TIMEOUT,
        credentialKey);
  }

  // ----- Finding 1: the public raw-key API fails closed -----

  @Test
  void publicRawRunOptionsFailsClosedBeforeAnyHttpRequest() throws Exception {
    URI endpoint = stubEndpoint();
    LabelExtractor.Options options = options(endpoint, dir.resolve("out.ttl"), INTERNAL_KEY);

    assertThatThrownBy(() -> LabelExtractor.run(options))
        .isInstanceOf(ExtractFailedException.class)
        .hasMessageContaining("raw-key execution is not allowed");
    assertThatThrownBy(() -> LabelExtractor.run(options, Clock.systemUTC()))
        .isInstanceOf(ExtractFailedException.class)
        .hasMessageContaining("raw-key execution is not allowed");
    assertThat(requestsSeen.get()).isEqualTo(0);
  }

  @Test
  void theEightArgumentConstructorWithPublicRunFailsClosed() throws Exception {
    URI endpoint = stubEndpoint();
    // The pre-credential signature carries no key; with the public entry it fails closed too.
    LabelExtractor.Options legacy =
        new LabelExtractor.Options(
            endpoint,
            QUERY,
            dir.resolve("out.ttl"),
            10_000,
            SOURCE,
            endpoint,
            LabelExtractor.DEFAULT_LANGUAGES,
            LabelExtractor.DEFAULT_TIMEOUT);

    assertThatThrownBy(() -> LabelExtractor.run(legacy)).isInstanceOf(ExtractFailedException.class);
    assertThat(requestsSeen.get()).isEqualTo(0);
  }

  @Test
  void configAwareEntryRejectsAnInternalKeyGuardWithZeroRequests() throws Exception {
    URI endpoint = stubEndpoint();
    Path config = ReviewedConfigFixtures.writePublicKeyConfig(dir, SOURCE, endpoint, PUBLIC_KEY);
    // The guard offers the INTERNAL level key; it does not match the resolved public key.
    LabelExtractor.Options options = options(endpoint, dir.resolve("out.ttl"), INTERNAL_KEY);

    assertThatThrownBy(
            () ->
                LabelExtractor.run(
                    config,
                    SOURCE,
                    options,
                    Clock.systemUTC(),
                    resolverFor(Map.of(PUBLIC_KEY, PUBLIC_SECRET, INTERNAL_KEY, INTERNAL_SECRET))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("does not match");
    assertThat(requestsSeen.get()).isEqualTo(0);
    assertThat(authorizationHeaders).isEmpty();
  }

  // ----- Finding 2: the endpoint is the bound data source's URL -----

  @Test
  void configAwareEntryRejectsACrossSourceEndpointWithZeroRequests() throws Exception {
    URI sourceUrl = stubEndpoint();
    URI otherEndpoint = stubEndpoint();
    Path config = ReviewedConfigFixtures.writePublicKeyConfig(dir, SOURCE, sourceUrl, PUBLIC_KEY);
    // The request endpoint is a DIFFERENT source than the bound data source URL.
    LabelExtractor.Options options = options(otherEndpoint, dir.resolve("out.ttl"), null);

    assertThatThrownBy(
            () ->
                LabelExtractor.run(
                    config,
                    SOURCE,
                    options,
                    Clock.systemUTC(),
                    resolverFor(Map.of(PUBLIC_KEY, PUBLIC_SECRET))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("does not match");
    // Neither the bound source nor the other endpoint received a request.
    assertThat(requestsSeen.get()).isEqualTo(0);
    assertThat(authorizationHeaders).isEmpty();
  }

  @Test
  void configAwareEntryDerivesEndpointAndSourceEndpointFromTheBoundSource() throws Exception {
    URI endpoint = stubEndpoint();
    Path config = ReviewedConfigFixtures.writePublicKeyConfig(dir, SOURCE, endpoint, PUBLIC_KEY);
    Path out = dir.resolve("labels.ttl");
    // sourceEndpoint is deliberately bogus: the entry must override it with the bound source URL.
    LabelExtractor.Options options =
        new LabelExtractor.Options(
            endpoint,
            QUERY,
            out,
            10_000,
            SOURCE,
            URI.create("https://bogus.example/ignored"),
            LabelExtractor.DEFAULT_LANGUAGES,
            LabelExtractor.DEFAULT_TIMEOUT,
            null);

    LabelExtractor.Result result =
        LabelExtractor.run(
            config,
            SOURCE,
            options,
            Clock.systemUTC(),
            resolverFor(Map.of(PUBLIC_KEY, PUBLIC_SECRET)));

    assertThat(result.resources()).isEqualTo(1);
    assertThat(authorizationHeaders).containsExactly(basicHeader(PUBLIC_SECRET));
    // The extract header records the bound data source URL, not the bogus sourceEndpoint.
    assertThat(Files.readString(out))
        .contains("# Source endpoint: " + endpoint)
        .doesNotContain("bogus.example");
  }

  // ----- Finding 3: runtime-valid configuration before key resolution -----

  @Test
  void configAwareEntryRejectsAnUnknownLevelNameWithZeroRequests() throws Exception {
    URI endpoint = stubEndpoint();
    Path config =
        ReviewedConfigFixtures.write(
            dir,
            "reviewed.yaml",
            ReviewedConfigFixtures.dataSourceYaml(
                SOURCE, endpoint, PUBLIC_KEY, Map.of("BOGUS", "some-key")));
    LabelExtractor.Options options = options(endpoint, dir.resolve("out.ttl"), null);

    assertThatThrownBy(
            () ->
                LabelExtractor.run(
                    config,
                    SOURCE,
                    options,
                    Clock.systemUTC(),
                    resolverFor(Map.of(PUBLIC_KEY, PUBLIC_SECRET))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("failed runtime validation");
    assertThat(requestsSeen.get()).isEqualTo(0);
  }

  @Test
  void configAwareEntryRejectsAMisspelledPublicLevelWithoutFallingBackToInternal()
      throws Exception {
    URI endpoint = stubEndpoint();
    // PUBLIC is misspelled (PUBLC), so without runtime validation the source credential-key would
    // fall back to INTERNAL_KEY. Both secrets are supplied to make that bypass observable.
    Path config =
        ReviewedConfigFixtures.write(
            dir,
            "reviewed.yaml",
            ReviewedConfigFixtures.dataSourceYaml(
                SOURCE,
                endpoint,
                INTERNAL_KEY,
                Map.of("PUBLC", PUBLIC_KEY, "INTERNAL", INTERNAL_KEY)));
    LabelExtractor.Options options = options(endpoint, dir.resolve("out.ttl"), null);

    Throwable failure =
        catchThrowable(
            () ->
                LabelExtractor.run(
                    config,
                    SOURCE,
                    options,
                    Clock.systemUTC(),
                    resolverFor(Map.of(PUBLIC_KEY, PUBLIC_SECRET, INTERNAL_KEY, INTERNAL_SECRET))));

    // Aggregated assertions make the mutation proof explicit: removing unknown-level validation
    // resolves the INTERNAL fallback and sends its Basic header, failing all three assertions.
    SoftAssertions.assertSoftly(
        softly -> {
          softly
              .assertThat(failure)
              .isInstanceOf(IllegalArgumentException.class)
              .hasMessageContaining("failed runtime validation");
          softly.assertThat(requestsSeen.get()).isEqualTo(0);
          softly.assertThat(authorizationHeaders).isEmpty();
        });
  }

  @Test
  void configAwareEntryRejectsAWrongKindWithZeroRequests() throws Exception {
    URI endpoint = stubEndpoint();
    // kind csv is a runtime-supported kind but wrong for this SPARQL label tool.
    Path config =
        ReviewedConfigFixtures.write(
            dir,
            "reviewed.yaml",
            "spiegel:\n  data-sources:\n    "
                + SOURCE
                + ":\n      kind: csv\n      url: "
                + endpoint
                + "\n      credential-key: "
                + PUBLIC_KEY
                + "\n");
    LabelExtractor.Options options = options(endpoint, dir.resolve("out.ttl"), null);

    assertThatThrownBy(
            () ->
                LabelExtractor.run(
                    config,
                    SOURCE,
                    options,
                    Clock.systemUTC(),
                    resolverFor(Map.of(PUBLIC_KEY, PUBLIC_SECRET))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("not a SPARQL source");
    assertThat(requestsSeen.get()).isEqualTo(0);
  }

  @Test
  void configAwareEntryRejectsAMissingUrlWithZeroRequests() throws Exception {
    URI endpoint = stubEndpoint();
    // No url in the reviewed configuration.
    Path config =
        ReviewedConfigFixtures.write(
            dir,
            "reviewed.yaml",
            ReviewedConfigFixtures.dataSourceYaml(SOURCE, null, PUBLIC_KEY, Map.of()));
    LabelExtractor.Options options = options(endpoint, dir.resolve("out.ttl"), null);

    assertThatThrownBy(
            () ->
                LabelExtractor.run(
                    config,
                    SOURCE,
                    options,
                    Clock.systemUTC(),
                    resolverFor(Map.of(PUBLIC_KEY, PUBLIC_SECRET))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("failed runtime validation");
    assertThat(requestsSeen.get()).isEqualTo(0);
  }
}
