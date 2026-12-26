package be.vlaanderen.omgeving.spiegel.tools.labels;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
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
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of the credential-bearing execution of the label extraction tool (spec 094, AC-2.1, per the
 * product owner's choice "met inloggegevens bouwen"): the configured query runs against the source
 * endpoint with the source's <b>public</b> credentials — the same Basic {@code Authorization}
 * header the outbound SPARQL adapters build from the data source's {@code credential-key} and the
 * platform's secret store (ADR 0028, decision 6). Missing or wrong credentials fail clearly without
 * leaking secret values, and there is no anonymous fallback.
 *
 * <p>Evidence precise per review turn 1, finding 4: the stub captures <b>every</b> request (count
 * and headers), so a refusal proves there is no anonymous retry; the configured {@code LIMIT} is
 * verified as query <b>text</b> received by the stub, the post-response resource bound is pinned
 * separately by {@code LabelExtractorTest}, and the configured timeout is passed to the Jena
 * builder but not measured here; CLI tests assert the in-JVM {@code run} return codes — {@code
 * main} maps them to {@code System.exit}, so OS process exit codes are not exercised; atomicity
 * evidence is file-level (the previous extract's bytes are unchanged after a failure).
 */
class LabelExtractorCredentialsTest {

  private static final String KEY = "source-public";
  private static final String SOURCE = "algemeen";
  private static final String SECRET = "public-user:public-pass";
  private static final String WRONG_SECRET = "public-user:wrong-pass";
  private static final String EXPECTED_HEADER =
      "Basic " + Base64.getEncoder().encodeToString(SECRET.getBytes(StandardCharsets.UTF_8));
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String A = "https://data.algemeen.example.org/id/concept/A";
  private static final String QUERY =
      "SELECT ?resource ?predicate ?label WHERE { ?resource ?predicate ?label } LIMIT 500";

  @TempDir Path dir;

  private HttpServer server;
  private final AtomicInteger requestsSeen = new AtomicInteger();
  private final List<String> authorizationHeaders = new CopyOnWriteArrayList<>();
  private final AtomicReference<String> querySeen = new AtomicReference<>();

  @AfterEach
  void stopServer() {
    if (server != null) {
      server.stop(0);
    }
  }

  /** One label row as a SPARQL/JSON result body. */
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

  /** A refusal body that deliberately carries leak markers. */
  private static String refusalBody(String marker, String secret) {
    return marker
        + " "
        + secret
        + " "
        + Base64.getEncoder().encodeToString(secret.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * Starts a stub endpoint that captures the {@code Authorization} header and the query text of
   * <b>every</b> request and answers with the given status and body.
   */
  private URI stubEndpoint(int status, String body) throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/sparql",
        exchange -> {
          requestsSeen.incrementAndGet();
          authorizationHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
          String requestBody =
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          String rawQuery = exchange.getRequestURI().getRawQuery();
          querySeen.set(
              URLDecoder.decode(
                  requestBody + "&" + (rawQuery == null ? "" : rawQuery), StandardCharsets.UTF_8));
          byte[] response = body.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/sparql-results+json");
          exchange.sendResponseHeaders(status, response.length);
          exchange.getResponseBody().write(response);
          exchange.close();
        });
    server.start();
    return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/sparql");
  }

  /** A fake secret store: the credential key resolves to the given secret, as the CI env would. */
  private static SecretResolver resolverReturning(String secret) {
    return key -> KEY.equals(key) ? Optional.of(secret) : Optional.empty();
  }

  private static LabelExtractor.Options options(URI endpoint, Path out, String credentialKey) {
    return new LabelExtractor.Options(
        endpoint,
        QUERY,
        out,
        10_000,
        "algemeen",
        endpoint,
        LabelExtractor.DEFAULT_LANGUAGES,
        LabelExtractor.DEFAULT_TIMEOUT,
        credentialKey);
  }

  /**
   * Command-line arguments for a run, including the reviewed configuration whose public credential
   * key is the test key (the raw --credential-key guard matches it).
   */
  private String[] cliArgs(URI endpoint, Path query, Path out) throws IOException {
    Path config = ReviewedConfigFixtures.writePublicKeyConfig(dir, SOURCE, endpoint, KEY);
    return ReviewedConfigFixtures.withConfig(
        new String[] {
          "--endpoint", endpoint.toString(),
          "--query-file", query.toString(),
          "--out", out.toString(),
          "--credential-key", KEY
        },
        config,
        SOURCE);
  }

  @Test
  void theConfiguredBoundedQueryRunsWithTheSourcePublicCredentials() throws Exception {
    URI endpoint = stubEndpoint(200, oneRowJson());
    Path out = dir.resolve("labels.ttl");

    LabelExtractor.Result result =
        LabelExtractor.run(
            options(endpoint, out, KEY), Clock.systemUTC(), resolverReturning(SECRET));

    assertThat(result.resources()).isEqualTo(1);
    // The source's public credentials go out as the same Basic header the adapters build.
    assertThat(authorizationHeaders).containsExactly(EXPECTED_HEADER);
    // The query text that goes out is the configured one, carrying its own LIMIT as defence in
    // depth. This pins the configured LIMIT as text only: the post-response resource bound is
    // pinned by LabelExtractorTest.aSourceExceedingTheBoundFailsAndLeavesThePreviousExtract, and
    // the configured timeout is handed to the Jena builder but not measured here.
    assertThat(querySeen.get())
        .contains("SELECT ?resource ?predicate ?label")
        .contains("LIMIT 500");
    // One invocation sends exactly one request; off-request execution itself is pinned by the
    // architecture check in LabelExtractToolArchitectureTest, not by this count.
    assertThat(requestsSeen.get()).isEqualTo(1);
    assertThat(Files.readString(out)).contains("<" + A + "> <" + RDFS_LABEL + "> \"Alpha\"@nl .");
  }

  @Test
  void theCliSendsThePublicCredentialsAndReportsSuccessWithoutLeakingSecrets() throws Exception {
    URI endpoint = stubEndpoint(200, oneRowJson());
    Path query = dir.resolve("labels.rq");
    Files.writeString(query, QUERY);
    Path out = dir.resolve("labels.ttl");
    ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    PrintStream o = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
    PrintStream e = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

    // In-JVM run() return code; main() maps it to System.exit, so the OS process exit code is not
    // exercised here.
    int code = LabelExtractTool.run(cliArgs(endpoint, query, out), o, e, resolverReturning(SECRET));

    assertThat(code).isEqualTo(0);
    assertThat(authorizationHeaders).containsExactly(EXPECTED_HEADER);
    String report =
        outBytes.toString(StandardCharsets.UTF_8) + errBytes.toString(StandardCharsets.UTF_8);
    assertThat(report).contains("Wrote");
    FailureReports.assertSanitizedReport(report, SECRET);
  }

  @Test
  void aMissingCredentialKeyFailsBeforeAnyQueryIsSent() throws Exception {
    URI endpoint = stubEndpoint(200, oneRowJson());
    Path out = dir.resolve("labels.ttl");

    assertThatThrownBy(
            () ->
                LabelExtractor.run(
                    options(endpoint, out, null), Clock.systemUTC(), resolverReturning(SECRET)))
        .isInstanceOf(ExtractFailedException.class)
        .hasMessageContaining("No credential key");
    assertThatThrownBy(
            () ->
                LabelExtractor.run(
                    options(endpoint, out, " "), Clock.systemUTC(), resolverReturning(SECRET)))
        .isInstanceOf(ExtractFailedException.class)
        .hasMessageContaining("No credential key");
    // No anonymous fallback: not a single request went out and no extract was written.
    assertThat(requestsSeen.get()).isEqualTo(0);
    assertThat(out).doesNotExist();
  }

  @Test
  void theOldEightArgumentOptionsSignatureFailsClosedBeforeAnyQuery() throws Exception {
    URI endpoint = stubEndpoint(200, oneRowJson());
    Path out = dir.resolve("labels.ttl");
    // The pre-credential signature, kept for source and binary compatibility (review turn 1,
    // finding 2): it carries no credential key and therefore fails closed before any request —
    // there is no anonymous fallback (spec 094, AC-2.1).
    LabelExtractor.Options legacy =
        new LabelExtractor.Options(
            endpoint,
            QUERY,
            out,
            10_000,
            "algemeen",
            endpoint,
            LabelExtractor.DEFAULT_LANGUAGES,
            LabelExtractor.DEFAULT_TIMEOUT);

    assertThatThrownBy(
            () -> LabelExtractor.run(legacy, Clock.systemUTC(), resolverReturning(SECRET)))
        .isInstanceOf(ExtractFailedException.class)
        .hasMessageContaining("No credential key");
    assertThat(requestsSeen.get()).isEqualTo(0);
    assertThat(out).doesNotExist();
  }

  @Test
  void anUnresolvableCredentialKeyFailsClearlyWithoutLeakingSecrets() throws Exception {
    URI endpoint = stubEndpoint(200, oneRowJson());
    Path out = dir.resolve("labels.ttl");
    Files.writeString(out, "previous extract\n");

    assertThatThrownBy(
            () ->
                LabelExtractor.run(
                    options(endpoint, out, KEY), Clock.systemUTC(), key -> Optional.empty()))
        .isInstanceOf(ExtractFailedException.class)
        .satisfies(
            failure -> {
              // The failure names the key and the expected environment variable, not a secret.
              assertThat(failure.getMessage())
                  .contains(KEY)
                  .contains("SPIEGEL_SECRET_SOURCE_PUBLIC");
              FailureReports.assertSanitized(failure, SECRET);
            });
    assertThat(requestsSeen.get()).isEqualTo(0);
    assertThat(Files.readString(out)).isEqualTo("previous extract\n");
  }

  @Test
  void wrongCredentialsFailClearlyWithoutLeakingSecrets() throws Exception {
    URI endpoint = stubEndpoint(401, refusalBody("BODY-MARKER-401", WRONG_SECRET));
    Path out = dir.resolve("labels.ttl");
    Files.writeString(out, "previous extract\n");
    String wrongHeader =
        "Basic "
            + Base64.getEncoder().encodeToString(WRONG_SECRET.getBytes(StandardCharsets.UTF_8));

    assertThatThrownBy(
            () ->
                LabelExtractor.run(
                    options(endpoint, out, KEY),
                    Clock.systemUTC(),
                    resolverReturning(WRONG_SECRET)))
        .isInstanceOf(ExtractFailedException.class)
        .satisfies(
            failure -> {
              assertThat(failure.getMessage())
                  .contains("401")
                  .contains("rejected the configured public credentials");
              assertThat(failure.getCause()).isNull();
              // Username-only, password-only, raw base64 without the Basic prefix and the body
              // marker are all absent from message, cause chain and stack trace.
              FailureReports.assertSanitized(failure, WRONG_SECRET, "BODY-MARKER-401");
            });
    // Every request is captured: exactly one request, carrying the wrong credentials — no
    // anonymous retry without a header after the refusal.
    assertThat(requestsSeen.get()).isEqualTo(1);
    assertThat(authorizationHeaders).containsExactly(wrongHeader);
    assertThat(Files.readString(out)).isEqualTo("previous extract\n");
  }

  @Test
  void forbiddenCredentialsFailClearlyWithoutLeakingSecrets() throws Exception {
    URI endpoint = stubEndpoint(403, refusalBody("BODY-MARKER-403", WRONG_SECRET));
    Path out = dir.resolve("labels.ttl");
    Files.writeString(out, "previous extract\n");
    String wrongHeader =
        "Basic "
            + Base64.getEncoder().encodeToString(WRONG_SECRET.getBytes(StandardCharsets.UTF_8));

    assertThatThrownBy(
            () ->
                LabelExtractor.run(
                    options(endpoint, out, KEY),
                    Clock.systemUTC(),
                    resolverReturning(WRONG_SECRET)))
        .isInstanceOf(ExtractFailedException.class)
        .satisfies(
            failure -> {
              assertThat(failure.getMessage())
                  .contains("403")
                  .contains("rejected the configured public credentials");
              assertThat(failure.getCause()).isNull();
              FailureReports.assertSanitized(failure, WRONG_SECRET, "BODY-MARKER-403");
            });
    assertThat(requestsSeen.get()).isEqualTo(1);
    assertThat(authorizationHeaders).containsExactly(wrongHeader);
    assertThat(Files.readString(out)).isEqualTo("previous extract\n");
  }

  @Test
  void theCliFailsWithExit2OnRejectedCredentialsWithoutLeakingSecrets() throws Exception {
    URI endpoint = stubEndpoint(401, refusalBody("BODY-MARKER-401", WRONG_SECRET));
    Path query = dir.resolve("labels.rq");
    Files.writeString(query, QUERY);
    Path out = dir.resolve("labels.ttl");
    Files.writeString(out, "previous extract\n");
    ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    PrintStream o = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
    PrintStream e = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

    int code =
        LabelExtractTool.run(cliArgs(endpoint, query, out), o, e, resolverReturning(WRONG_SECRET));

    assertThat(code).isEqualTo(2);
    String report =
        outBytes.toString(StandardCharsets.UTF_8) + errBytes.toString(StandardCharsets.UTF_8);
    assertThat(report).contains("rejected the configured public credentials");
    FailureReports.assertSanitizedReport(report, WRONG_SECRET, "BODY-MARKER-401");
    assertThat(requestsSeen.get()).isEqualTo(1);
    assertThat(Files.readString(out)).isEqualTo("previous extract\n");
  }

  @Test
  void theCliRejectsARawKeyWithoutReviewedConfiguration() throws Exception {
    URI endpoint = stubEndpoint(200, oneRowJson());
    Path query = dir.resolve("labels.rq");
    Files.writeString(query, QUERY);
    Path out = dir.resolve("labels.ttl");
    ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    PrintStream o = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
    PrintStream e = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

    // A raw key is supplied but no reviewed configuration: the raw key alone is not trusted
    // (review turn 2, finding 5 — this test genuinely supplies the key it is named for).
    int code =
        LabelExtractTool.run(
            new String[] {
              "--endpoint", endpoint.toString(),
              "--query-file", query.toString(),
              "--out", out.toString(),
              "--credential-key", KEY
            },
            o,
            e,
            resolverReturning(SECRET));

    assertThat(code).isEqualTo(1);
    assertThat(errBytes.toString(StandardCharsets.UTF_8))
        .contains("--config is required")
        .contains("usage:");
    assertThat(requestsSeen.get()).isEqualTo(0);
    assertThat(out).doesNotExist();
  }

  @Test
  void theEnvironmentResolverFollowsThePlatformSecretStoreConvention() {
    // The same environment lookup as the runtime's ApplicationConfig.secretStore() bean
    // (ADR 0028, decision 6): SPIEGEL_SECRET_<KEY>, key trimmed, uppercased, non-alphanumeric
    // characters replaced by underscores.
    assertThat(EnvironmentSecretResolver.environmentVariableFor("source-public"))
        .isEqualTo("SPIEGEL_SECRET_SOURCE_PUBLIC");
    assertThat(EnvironmentSecretResolver.environmentVariableFor("a-b_c d"))
        .isEqualTo("SPIEGEL_SECRET_A_B_C_D");
    SecretResolver resolver = new EnvironmentSecretResolver();
    assertThat(resolver.secret("definitely-absent-ac21-key")).isEmpty();
    assertThat(resolver.secret(null)).isEmpty();
    assertThat(resolver.secret(" ")).isEmpty();
  }

  @Test
  void theProductionEnvResolverSendsTheSecretWhenTheEnvironmentValueIsPresent() throws Exception {
    // The production resolver class with only the OS environment injected (an in-JVM test cannot
    // set real environment variables); the CLI and extractor paths are the production ones.
    URI endpoint = stubEndpoint(200, oneRowJson());
    Path query = dir.resolve("labels.rq");
    Files.writeString(query, QUERY);
    Map<String, String> environment =
        Map.of(EnvironmentSecretResolver.environmentVariableFor(KEY), SECRET);
    ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    PrintStream o = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
    PrintStream e = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

    int code =
        LabelExtractTool.run(
            cliArgs(endpoint, query, dir.resolve("present.ttl")),
            o,
            e,
            new EnvironmentSecretResolver(environment::get));

    assertThat(code).isEqualTo(0);
    assertThat(authorizationHeaders).containsExactly(EXPECTED_HEADER);
    assertThat(requestsSeen.get()).isEqualTo(1);
  }

  @Test
  void theProductionEnvResolverFailsClosedWhenTheEnvironmentValueIsBlank() throws Exception {
    URI endpoint = stubEndpoint(200, oneRowJson());
    Path query = dir.resolve("labels.rq");
    Files.writeString(query, QUERY);
    Map<String, String> environment =
        Map.of(EnvironmentSecretResolver.environmentVariableFor(KEY), "   ");
    ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    PrintStream o = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
    PrintStream e = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

    int code =
        LabelExtractTool.run(
            cliArgs(endpoint, query, dir.resolve("blank.ttl")),
            o,
            e,
            new EnvironmentSecretResolver(environment::get));

    assertThat(code).isEqualTo(2);
    assertThat(errBytes.toString(StandardCharsets.UTF_8)).contains("SPIEGEL_SECRET_SOURCE_PUBLIC");
    FailureReports.assertSanitizedReport(
        outBytes.toString(StandardCharsets.UTF_8) + errBytes.toString(StandardCharsets.UTF_8),
        SECRET);
    assertThat(requestsSeen.get()).isEqualTo(0);
  }

  @Test
  void theProductionEnvResolverFailsClosedWhenTheEnvironmentValueIsAbsent() throws Exception {
    URI endpoint = stubEndpoint(200, oneRowJson());
    Path query = dir.resolve("labels.rq");
    Files.writeString(query, QUERY);
    ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    PrintStream o = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
    PrintStream e = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

    int code =
        LabelExtractTool.run(
            cliArgs(endpoint, query, dir.resolve("absent.ttl")),
            o,
            e,
            new EnvironmentSecretResolver(Map.<String, String>of()::get));

    assertThat(code).isEqualTo(2);
    assertThat(requestsSeen.get()).isEqualTo(0);
  }

  @Test
  void blankEnvironmentValuesFailClosedUnLikeTheRuntimeSecretStoreBean() {
    // Pinned intentional difference (review turn 1, finding 4e): the runtime's
    // ApplicationConfig.secretStore() bean returns Optional.ofNullable(System.getenv(...)) with no
    // blank filter, so a blank environment value counts as present there; the tool deliberately
    // fails closed on a blank value rather than sending an empty credential.
    Map<String, String> empty = Map.of(EnvironmentSecretResolver.environmentVariableFor(KEY), "");
    assertThat(new EnvironmentSecretResolver(empty::get).secret(KEY)).isEmpty();
    Map<String, String> blank =
        Map.of(EnvironmentSecretResolver.environmentVariableFor(KEY), "   ");
    assertThat(new EnvironmentSecretResolver(blank::get).secret(KEY)).isEmpty();
  }
}
