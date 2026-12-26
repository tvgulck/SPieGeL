package be.vlaanderen.omgeving.spiegel.tools.labels;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/**
 * Tests of the cross-domain label extraction tool (feature 094 phase 1, ADR 0122, spec 094 story 2)
 * against a stub SPARQL endpoint that answers SELECT queries with SPARQL/JSON results.
 */
@Isolated
class LabelExtractorTest {

  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String SKOS_PREF = "http://www.w3.org/2004/02/skos/core#prefLabel";
  private static final String DCT_TITLE = "http://purl.org/dc/terms/title";
  private static final String RDF_TYPE = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type";
  private static final String A = "https://data.algemeen.example.org/id/concept/A";
  private static final String B = "https://data.algemeen.example.org/id/concept/B";
  private static final String QUERY =
      "SELECT ?resource ?predicate ?label WHERE { ?resource ?predicate ?label } LIMIT 500";

  @TempDir Path dir;

  private HttpServer server;

  @AfterEach
  void stopServer() {
    if (server != null) {
      server.stop(0);
    }
  }

  /** Starts a stub endpoint that answers every query with the given SPARQL/JSON result. */
  private URI stubEndpoint(String bindingsJson) throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/sparql",
        exchange -> {
          byte[] body =
              ("{\"head\":{\"vars\":[\"resource\",\"predicate\",\"label\"]},\"results\":{\"bindings\":["
                      + bindingsJson
                      + "]}}")
                  .getBytes(StandardCharsets.UTF_8);
          exchange.getRequestBody().readAllBytes();
          exchange.getResponseHeaders().set("Content-Type", "application/sparql-results+json");
          exchange.sendResponseHeaders(200, body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });
    server.start();
    return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/sparql");
  }

  private static String uriBinding(String name, String value) {
    return "\"" + name + "\":{\"type\":\"uri\",\"value\":\"" + value + "\"}";
  }

  private static String literalBinding(String name, String text, String language) {
    String escaped = text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    return "\""
        + name
        + "\":{\"type\":\"literal\""
        + (language == null ? "" : ",\"xml:lang\":\"" + language + "\"")
        + ",\"value\":\""
        + escaped
        + "\"}";
  }

  private static String row(String resource, String predicate, String labelJson) {
    return "{"
        + uriBinding("resource", resource)
        + ","
        + uriBinding("predicate", predicate)
        + ","
        + labelJson
        + "}";
  }

  private static String label(String text, String language) {
    return literalBinding("label", text, language);
  }

  private static final String CREDENTIAL_KEY = "algemeen-public";
  private static final String SOURCE = "algemeen";
  private static final String SECRET = "public-user:public-pass";

  /**
   * A fake secret store (the platform's {@code SecretStore} convention, ADR 0028 decision 6): the
   * credential key resolves to the test secret, as the CI environment would supply it.
   */
  private static SecretResolver secrets() {
    return key -> CREDENTIAL_KEY.equals(key) ? Optional.of(SECRET) : Optional.empty();
  }

  private static LabelExtractor.Options options(URI endpoint, Path out, int maxResources) {
    return new LabelExtractor.Options(
        endpoint,
        QUERY,
        out,
        maxResources,
        "algemeen",
        endpoint,
        LabelExtractor.DEFAULT_LANGUAGES,
        LabelExtractor.DEFAULT_TIMEOUT,
        CREDENTIAL_KEY);
  }

  @Test
  void theExtractIsSortedTurtleWithHeaderAndContractFilters() throws Exception {
    // Rows in scrambled order, with rows outside the extract contract mixed in: a non-label
    // predicate, a language outside the interface languages, a non-literal label and a duplicate.
    String bindings =
        String.join(
            ",",
            row(B, RDFS_LABEL, label("Beta", "nl")),
            row(A, SKOS_PREF, label("Alpha", "en")),
            row(A, RDFS_LABEL, label("Alpha", "nl")),
            row(A, RDFS_LABEL, label("Alpha untagged", null)),
            row(A, RDF_TYPE, label("Ding", "nl")),
            row(A, RDFS_LABEL, label("Alphá", "fr")),
            row(A, RDFS_LABEL, uriBinding("label", "https://example.org/x")),
            row(A, RDFS_LABEL, label("Alpha", "nl")),
            row(B, SKOS_PREF, label("Beta", "en")),
            row(A, DCT_TITLE, label("Heer \"Lucht\"", "nl")));
    URI endpoint = stubEndpoint(bindings);
    Path out = dir.resolve("labels/algemeen.ttl");
    Clock clock = Clock.fixed(Instant.parse("2026-12-25T00:00:00Z"), ZoneOffset.UTC);

    LabelExtractor.Result result =
        LabelExtractor.run(options(endpoint, out, 10_000), clock, secrets());

    assertThat(result.resources()).isEqualTo(2);
    assertThat(result.labels()).isEqualTo(6);
    String content = Files.readString(out);
    assertThat(content)
        .startsWith(
            "# Cross-domain label extract (feature 094 phase 1, ADR 0122; format of ADR 0021,"
                + " decision 4).\n"
                + "# Source tenant: algemeen\n"
                + "# Source endpoint: "
                + endpoint
                + "\n"
                + "# Retrieved: 2026-12-25T00:00:00Z\n"
                + "# Resources: 2, bound: 10000\n");
    // The triple section is byte-exact and sorted by subject, predicate, language (untagged
    // first), text; the quote in the dct:title label is escaped.
    assertThat(content.lines().filter(line -> !line.startsWith("#")).toList())
        .containsExactly(
            "<" + A + "> <" + DCT_TITLE + "> \"Heer \\\"Lucht\\\"\"@nl .",
            "<" + A + "> <" + RDFS_LABEL + "> \"Alpha untagged\" .",
            "<" + A + "> <" + RDFS_LABEL + "> \"Alpha\"@nl .",
            "<" + A + "> <" + SKOS_PREF + "> \"Alpha\"@en .",
            "<" + B + "> <" + RDFS_LABEL + "> \"Beta\"@nl .",
            "<" + B + "> <" + SKOS_PREF + "> \"Beta\"@en .");
    assertThat(content).doesNotContain("Ding").doesNotContain("fr");
    // The extract is valid Turtle that the runtime's VocabularyLabels.parse can read back.
    Model model = ModelFactory.createDefaultModel();
    RDFDataMgr.read(model, new java.io.StringReader(content), null, Lang.TURTLE);
    assertThat(
            model
                .listStatements(
                    null,
                    model.createProperty(RDFS_LABEL),
                    (org.apache.jena.rdf.model.RDFNode) null)
                .toList())
        .hasSize(3);
  }

  @Test
  void aSourceExceedingTheBoundFailsAndLeavesThePreviousExtract() throws Exception {
    String bindings =
        String.join(
            ",",
            row(A, RDFS_LABEL, label("Alpha", "nl")),
            row(B, RDFS_LABEL, label("Beta", "nl")),
            row(
                "https://data.algemeen.example.org/id/concept/C",
                RDFS_LABEL,
                label("Gamma", "nl")));
    URI endpoint = stubEndpoint(bindings);
    Path out = dir.resolve("labels/algemeen.ttl");
    Files.createDirectories(out.getParent());
    Files.writeString(out, "previous extract\n");

    assertThatThrownBy(
            () -> LabelExtractor.run(options(endpoint, out, 2), Clock.systemUTC(), secrets()))
        .isInstanceOf(ExtractFailedException.class)
        .hasMessageContaining("bound of 2 resources");
    assertThat(Files.readString(out)).isEqualTo("previous extract\n");
  }

  @Test
  void anUnreachableSourceFailsAndLeavesThePreviousExtract() throws Exception {
    Path out = dir.resolve("labels/algemeen.ttl");
    Files.createDirectories(out.getParent());
    Files.writeString(out, "previous extract\n");

    assertThatThrownBy(
            () ->
                LabelExtractor.run(
                    options(URI.create("http://127.0.0.1:1/sparql"), out, 10_000),
                    Clock.systemUTC(),
                    secrets()))
        .isInstanceOf(ExtractFailedException.class)
        .hasMessageContaining("could not be queried");
    assertThat(Files.readString(out)).isEqualTo("previous extract\n");
  }

  @Test
  void theCliReportsUsageErrorsFailuresAndSuccess() throws Exception {
    ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    PrintStream out = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
    PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);
    URI unreachable = URI.create("http://127.0.0.1:1/sparql");
    Path config =
        ReviewedConfigFixtures.writePublicKeyConfig(dir, SOURCE, unreachable, CREDENTIAL_KEY);

    // Usage error: no arguments.
    assertThat(LabelExtractTool.run(new String[] {}, out, err)).isEqualTo(1);
    assertThat(errBytes.toString(StandardCharsets.UTF_8)).contains("usage:");

    // Usage error: a query that does not project the contract variables.
    Path badQuery = dir.resolve("bad.rq");
    Files.writeString(badQuery, "SELECT ?resource WHERE { ?resource ?p ?o }");
    errBytes.reset();
    assertThat(
            LabelExtractTool.run(
                new String[] {
                  "--endpoint",
                  "http://127.0.0.1:1/sparql",
                  "--query-file",
                  badQuery.toString(),
                  "--out",
                  dir.resolve("x.ttl").toString(),
                  "--credential-key",
                  CREDENTIAL_KEY,
                  "--config",
                  config.toString(),
                  "--source",
                  SOURCE
                },
                out,
                err,
                secrets()))
        .isEqualTo(1);
    assertThat(errBytes.toString(StandardCharsets.UTF_8)).contains("?predicate");

    // Extraction failure: the source is unreachable; the report names the failure.
    Path query = dir.resolve("labels.rq");
    Files.writeString(query, QUERY);
    errBytes.reset();
    assertThat(
            LabelExtractTool.run(
                new String[] {
                  "--endpoint",
                  "http://127.0.0.1:1/sparql",
                  "--query-file",
                  query.toString(),
                  "--out",
                  dir.resolve("x.ttl").toString(),
                  "--credential-key",
                  CREDENTIAL_KEY,
                  "--config",
                  config.toString(),
                  "--source",
                  SOURCE
                },
                out,
                err,
                secrets()))
        .isEqualTo(2);
    assertThat(errBytes.toString(StandardCharsets.UTF_8)).contains("Label extract failed");

    // Success against the stub endpoint; the reviewed configuration's URL is the stub URL, so the
    // request endpoint matches the bound data source (review turn 2, finding 2).
    URI endpoint = stubEndpoint(row(A, RDFS_LABEL, label("Alpha", "nl")));
    config = ReviewedConfigFixtures.writePublicKeyConfig(dir, SOURCE, endpoint, CREDENTIAL_KEY);
    Path extract = dir.resolve("labels/algemeen.ttl");
    outBytes.reset();
    errBytes.reset();
    assertThat(
            LabelExtractTool.run(
                new String[] {
                  "--endpoint",
                  endpoint.toString(),
                  "--query-file",
                  query.toString(),
                  "--out",
                  extract.toString(),
                  "--source-tenant",
                  "algemeen",
                  "--max-resources",
                  "100",
                  "--credential-key",
                  CREDENTIAL_KEY,
                  "--config",
                  config.toString(),
                  "--source",
                  SOURCE
                },
                out,
                err,
                secrets()))
        .isEqualTo(0);
    assertThat(outBytes.toString(StandardCharsets.UTF_8)).contains("Wrote").contains("1 resources");
    assertThat(Files.readString(extract)).contains("\"Alpha\"@nl");
  }

  @Test
  void anUnsupportedAtomicMoveFailsClosedAndPreservesThePreviousExtract() throws Exception {
    URI endpoint = stubEndpoint(row(A, RDFS_LABEL, label("Alpha", "nl")));
    Path outputDirectory = Files.createDirectory(dir.resolve("atomic-engine"));
    Path out = outputDirectory.resolve("previous.ttl");
    byte[] previousBytes = nonUtf8PreviousBytes();
    Files.write(out, previousBytes);
    AtomicMoveProbe probe = new AtomicMoveProbe();
    Throwable failure;
    try (probe) {
      failure =
          catchThrowable(
              () ->
                  LabelExtractor.run(options(endpoint, out, 10_000), Clock.systemUTC(), secrets()));
    }

    byte[] actualBytes = Files.readAllBytes(out);
    List<Path> children = directoryChildren(outputDirectory);
    SoftAssertions.assertSoftly(
        softly -> {
          softly.assertThat(failure).isInstanceOf(ExtractFailedException.class);
          if (failure != null) {
            softly.assertThat(failure.getCause()).isSameAs(probe.failure.get());
            softly
                .assertThat(failure.getCause())
                .isExactlyInstanceOf(AtomicMoveNotSupportedException.class);
          }
          assertAtomicMoveState(softly, probe, out, previousBytes, actualBytes, children);
        });
    if (failure != null) {
      FailureReports.assertSanitized(failure, SECRET);
    }
  }

  @Test
  void theCliStopsWithExitTwoWhenAtomicMoveIsUnsupported() throws Exception {
    URI endpoint = stubEndpoint(row(A, RDFS_LABEL, label("Alpha", "nl")));
    Path outputDirectory = Files.createDirectory(dir.resolve("atomic-cli"));
    Path out = outputDirectory.resolve("previous.ttl");
    byte[] previousBytes = nonUtf8PreviousBytes();
    Files.write(out, previousBytes);
    Path query = dir.resolve("atomic-cli.rq");
    Files.writeString(query, QUERY);
    Path config =
        ReviewedConfigFixtures.writePublicKeyConfig(dir, SOURCE, endpoint, CREDENTIAL_KEY);
    String[] args =
        ReviewedConfigFixtures.withConfig(
            new String[] {
              "--endpoint", endpoint.toString(),
              "--query-file", query.toString(),
              "--out", out.toString(),
              "--source-tenant", SOURCE,
              "--credential-key", CREDENTIAL_KEY
            },
            config,
            SOURCE);
    ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    PrintStream stdout = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
    PrintStream stderr = new PrintStream(errBytes, true, StandardCharsets.UTF_8);
    AtomicMoveProbe probe = new AtomicMoveProbe();
    int exitCode;
    try (probe) {
      exitCode = LabelExtractTool.run(args, stdout, stderr, secrets());
    }

    byte[] actualBytes = Files.readAllBytes(out);
    List<Path> children = directoryChildren(outputDirectory);
    String report =
        outBytes.toString(StandardCharsets.UTF_8) + errBytes.toString(StandardCharsets.UTF_8);
    SoftAssertions.assertSoftly(
        softly -> {
          softly.assertThat(exitCode).isEqualTo(2);
          softly.assertThat(report).contains("Label extract failed");
          assertAtomicMoveState(softly, probe, out, previousBytes, actualBytes, children);
        });
    FailureReports.assertSanitizedReport(report, SECRET);
  }

  private static byte[] nonUtf8PreviousBytes() {
    return new byte[] {(byte) 0xC3, (byte) 0x28, (byte) 0xFF, 0x00, 0x41};
  }

  private static List<Path> directoryChildren(Path directory) throws IOException {
    try (Stream<Path> children = Files.list(directory)) {
      return children.toList();
    }
  }

  private static void assertAtomicMoveState(
      SoftAssertions softly,
      AtomicMoveProbe probe,
      Path out,
      byte[] previousBytes,
      byte[] actualBytes,
      List<Path> children) {
    softly.assertThat(probe.moves.get()).isEqualTo(1);
    softly.assertThat(probe.moveOptions).hasSize(1);
    if (!probe.moveOptions.isEmpty()) {
      softly
          .assertThat(probe.moveOptions.get(0))
          .contains(StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
    softly.assertThat(probe.target.get()).isEqualTo(out.toAbsolutePath());
    softly.assertThat(probe.sourceExistedAtMove.get()).isTrue();
    softly.assertThat(Files.exists(probe.source.get())).isFalse();
    softly.assertThat(actualBytes).containsExactly(previousBytes);
    softly.assertThat(children).containsExactly(out);
  }

  /** A scoped Files mock that fails only the first move and executes every later move for real. */
  private static final class AtomicMoveProbe implements AutoCloseable {
    private final AtomicInteger moves = new AtomicInteger();
    private final List<Set<CopyOption>> moveOptions = new CopyOnWriteArrayList<>();
    private final AtomicReference<Path> source = new AtomicReference<>();
    private final AtomicReference<Path> target = new AtomicReference<>();
    private final AtomicBoolean sourceExistedAtMove = new AtomicBoolean();
    private final AtomicReference<AtomicMoveNotSupportedException> failure =
        new AtomicReference<>();
    private final MockedStatic<Files> mockedFiles;

    private AtomicMoveProbe() {
      mockedFiles =
          Mockito.mockStatic(
              Files.class,
              invocation -> {
                if (invocation.getMethod().getName().equals("move")) {
                  int move = moves.incrementAndGet();
                  CopyOption[] options = (CopyOption[]) invocation.getRawArguments()[2];
                  moveOptions.add(Set.copyOf(Arrays.asList(options)));
                  if (move == 1) {
                    Path sourcePath = invocation.getArgument(0);
                    Path targetPath = invocation.getArgument(1);
                    source.set(sourcePath);
                    target.set(targetPath);
                    // A non-move invocation: the default answer below calls the real method.
                    sourceExistedAtMove.set(Files.exists(sourcePath));
                    AtomicMoveNotSupportedException exception =
                        new AtomicMoveNotSupportedException(
                            sourcePath.toString(),
                            targetPath.toString(),
                            "forced atomic move failure");
                    failure.set(exception);
                    throw exception;
                  }
                }
                // Every non-move invocation, and every subsequent move, calls the real method.
                return invocation.callRealMethod();
              });
    }

    @Override
    public void close() {
      mockedFiles.close();
    }
  }
}
