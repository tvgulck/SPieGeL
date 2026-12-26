package be.vlaanderen.omgeving.spiegel.tools.labels;

import be.vlaanderen.omgeving.spiegel.config.DataSourceProperties;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import org.apache.jena.atlas.web.HttpException;
import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QuerySolution;
import org.apache.jena.query.ResultSet;
import org.apache.jena.rdf.model.Literal;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.sparql.engine.http.QueryExceptionHTTP;
import org.apache.jena.sparql.exec.http.QueryExecutionHTTP;
import org.apache.jena.sparql.exec.http.QueryExecutionHTTPBuilder;

/**
 * The cross-domain label extraction of feature 094 phase 1 (ADR 0122, spec 094 story 2): runs one
 * configured, bounded {@code SELECT} against the source tenant's <b>public</b> endpoint and writes
 * a sorted, diff-readable Turtle extract ahead of time — never while a request is handled
 * (NFR-SEC-06). The extract is consumed through the explicit {@code
 * label-sources.cross-domain-files} component. At each fresh process-JVM start, the runtime builds
 * one immutable AC-2.5 snapshot per tenant, fingerprinting every configured file in order with its
 * classpath path and SHA-256; a refresh therefore lands at a new OS process/JVM start, not through
 * same-JVM live reload.
 *
 * <p>The configured query projects exactly three variables — {@code ?resource} (the resource IRI),
 * {@code ?predicate} (the label predicate) and {@code ?label} (the label literal) — and should
 * carry its own {@code LIMIT} as defence in depth. The tool enforces the extract contract itself,
 * whatever the query returns:
 *
 * <ul>
 *   <li>only the three label predicates of ADR 0021, decision 4 ({@code rdfs:label}, {@code
 *       skos:prefLabel}, {@code dct:title}) are kept;
 *   <li>only literals in the configured interface languages or untagged are kept;
 *   <li>at most {@code maxResources} distinct resources: a source that exceeds the bound fails the
 *       refresh with a clear message instead of producing an unbounded extract (AC-2.3);
 *   <li>the output is written with an atomic move — on any failure the previous extract stays
 *       untouched and the failure is reported (AC-2.4). The target filesystem must support {@code
 *       ATOMIC_MOVE}; an unsupported atomic move fails closed before replacing the previous
 *       extract, with no non-atomic fallback.
 * </ul>
 *
 * <p>The tool runs with the source's <b>public</b> credentials only (spec 094, AC-2.1, per the
 * product owner's choice "met inloggegevens bouwen"). The public config-aware entry reads the
 * reviewed {@code spiegel.data-sources} configuration and resolves {@code
 * level-credential-keys.PUBLIC} when present, otherwise the source {@code credential-key} fallback
 * (FR-AC-03, ADR 0047). It validates the source and bound URL and checks the optional credential
 * guard before any HTTP request. The key resolves through the platform's secret-store convention
 * (ADR 0028, decision 6) into a {@code username:password} secret, sent as the same Basic {@code
 * Authorization} header the outbound SPARQL adapters build ({@code
 * SparqlQueryPort.authorizationFor}).
 *
 * <p>The public raw-key signatures fail closed; the package-private engine has only the validated
 * config-aware delegation, pinned by {@code LabelExtractToolArchitectureTest}. {@link
 * SecretResolver} is public so programmatic callers can inject the secret lookup, while the command
 * line uses the environment-based implementation. There is no anonymous or raw-key fallback.
 * Credential values never appear in logs, reports or exception messages: every failure report is
 * sanitized at the source.
 */
public final class LabelExtractor {

  /** The label predicates of an extract (ADR 0021, decision 4), as IRI strings. */
  public static final List<String> LABEL_PROPERTIES =
      List.of(
          "http://www.w3.org/2000/01/rdf-schema#label",
          "http://www.w3.org/2004/02/skos/core#prefLabel",
          "http://purl.org/dc/terms/title");

  /** The default bound of distinct resources per extract (spec 094, Open Choices 2). */
  public static final int DEFAULT_MAX_RESOURCES = 10_000;

  /** The default interface languages kept in an extract (base English and Dutch). */
  public static final Set<String> DEFAULT_LANGUAGES = Set.of("en", "nl");

  /** The default query time-out of the extraction. */
  public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

  private LabelExtractor() {}

  /**
   * The options of one extraction run.
   *
   * @param credentialKey an optional guard compared with the public key resolved from the reviewed
   *     data-source configuration by the config-aware entry; never the secret itself. A mismatch is
   *     rejected before HTTP. The public raw-key entries refuse execution, so there is no anonymous
   *     or raw-key fallback (spec 094, AC-2.1). Appended at the END of the record, per the
   *     insertion-position rule
   */
  public record Options(
      URI endpoint,
      String query,
      Path out,
      int maxResources,
      String sourceTenant,
      URI sourceEndpoint,
      Set<String> languages,
      Duration timeout,
      String credentialKey) {

    public Options {
      if (maxResources < 1) {
        maxResources = DEFAULT_MAX_RESOURCES;
      }
      languages =
          languages == null || languages.isEmpty() ? DEFAULT_LANGUAGES : Set.copyOf(languages);
      timeout = timeout == null ? DEFAULT_TIMEOUT : timeout;
      sourceEndpoint = sourceEndpoint == null ? endpoint : sourceEndpoint;
    }

    /**
     * Kept so existing callers compile unchanged (review turn 1, finding 2): no credential key,
     * which fails closed before any query is sent — the extraction runs with the source's public
     * credentials only (spec 094, AC-2.1); there is no anonymous fallback.
     */
    public Options(
        URI endpoint,
        String query,
        Path out,
        int maxResources,
        String sourceTenant,
        URI sourceEndpoint,
        Set<String> languages,
        Duration timeout) {
      this(
          endpoint,
          query,
          out,
          maxResources,
          sourceTenant,
          sourceEndpoint,
          languages,
          timeout,
          null);
    }
  }

  /** The report of a successful extraction. */
  public record Result(int resources, int labels, Path written) {}

  /** One kept label of a resource: its predicate, text and language tag ("" when untagged). */
  private record Label(String predicate, String text, String language) {}

  /**
   * Fail-closed compatibility delegate (review turn 2, finding 1): raw-key execution through the
   * public API is not allowed — the public credential must be resolved from the reviewed
   * configuration. Kept so existing callers still link; it refuses before any HTTP request. Use
   * {@link #run(Path, String, Options, Clock, SecretResolver)}.
   */
  public static Result run(Options options) throws ExtractFailedException {
    return run(options, Clock.systemUTC());
  }

  /**
   * Fail-closed compatibility delegate (review turn 2, finding 1): see {@link #run(Options)}.
   *
   * @throws ExtractFailedException always — raw-key execution fails closed before any HTTP request
   */
  public static Result run(Options options, Clock clock) throws ExtractFailedException {
    throw new ExtractFailedException(
        "raw-key execution is not allowed: resolve the source's public credential from the"
            + " reviewed configuration via run(configFile, source, options, clock, secrets) (spec"
            + " 094, AC-2.1); there is no anonymous or raw-key fallback");
  }

  /**
   * Config-aware execution entry (review turn 2, findings 1-3) — the only public way to execute.
   * Loads and validates the reviewed data-source configuration, resolves the source's PUBLIC
   * credential key, checks the optional raw-key guard in {@code options.credentialKey()} and that
   * the request endpoint matches the bound data source's URL, and only then fetches. The extract's
   * source endpoint is the bound data source's URL. Programmatic callers outside this package
   * inject the secret lookup through the public {@link SecretResolver} interface.
   *
   * @throws IllegalArgumentException when the configuration is unreadable or invalid, the source is
   *     unknown or not a valid SPARQL source, no public key is configured, the guard key mismatches
   *     or the endpoint differs from the bound source URL — all before any HTTP request
   * @throws ExtractFailedException when secret resolution, query/setup or the atomic write fails;
   *     the previous extract at {@code out} is left untouched in every case
   */
  public static Result run(
      Path configFile, String source, Options options, Clock clock, SecretResolver secrets)
      throws ExtractFailedException {
    SourceConfiguration config = SourceConfiguration.load(configFile);
    DataSourceProperties dataSource = config.requireValidSparqlSource(source);
    String publicKey = config.publicCredentialKey(source);
    if (options.credentialKey() != null && !options.credentialKey().equals(publicKey)) {
      throw new IllegalArgumentException(
          "the supplied credential key does not match the data source's public credential key in"
              + " the reviewed configuration; an internal or level key is rejected (spec 094,"
              + " AC-2.1)");
    }
    if (options.endpoint() == null || !options.endpoint().equals(dataSource.url())) {
      throw new IllegalArgumentException(
          "the request endpoint does not match the data source '"
              + source
              + "' URL in the reviewed configuration; credentials are only sent to the bound source"
              + " (spec 094, AC-2.1)");
    }
    Options resolved =
        new Options(
            dataSource.url(),
            options.query(),
            options.out(),
            options.maxResources(),
            options.sourceTenant(),
            dataSource.url(),
            options.languages(),
            options.timeout(),
            publicKey);
    return run(resolved, clock, secrets);
  }

  /**
   * Runs the extraction with a given clock and secret resolver. This is the package-private engine:
   * the config-aware entry above resolves and validates the credential before its sole production
   * delegation here, pinned by {@code LabelExtractToolArchitectureTest}. Tests use it directly to
   * pin the extract contract; no public raw-key route is provided.
   */
  static Result run(Options options, Clock clock, SecretResolver secrets)
      throws ExtractFailedException {
    Map<String, List<Label>> labelsByResource = fetch(options, secrets);
    String turtle = serialize(options, labelsByResource, clock);
    writeAtomically(options.out(), turtle);
    int labels = labelsByResource.values().stream().mapToInt(List::size).sum();
    return new Result(labelsByResource.size(), labels, options.out());
  }

  /**
   * The {@code Authorization} header value of the source's public credentials: the configured
   * credential key resolved through the platform's secret-store convention into a {@code
   * username:password} secret, sent as the same Basic header the outbound SPARQL adapters build
   * ({@code SparqlQueryPort.authorizationFor}). Fails before any query is sent when the key is
   * missing or resolves to nothing — there is no anonymous fallback (spec 094, AC-2.1) — and the
   * failure names the key and the expected environment variable, never the secret value.
   */
  private static String authorizationOf(Options options, SecretResolver secrets)
      throws ExtractFailedException {
    String key = options.credentialKey();
    if (key == null || key.isBlank()) {
      throw new ExtractFailedException(
          "No credential key configured: the extraction runs with the source's public credentials"
              + " only (spec 094, AC-2.1); configure the data source's public credential-key"
              + " (--credential-key on the command line)");
    }
    Optional<String> secret;
    try {
      secret = secrets.secret(key);
    } catch (RuntimeException e) {
      // A failing resolver is a setup failure: the report names the key only — never the
      // resolver's message or cause, which could carry credential material (review turn 1,
      // finding 1).
      throw new ExtractFailedException(
          "The credential key '"
              + key
              + "' could not be resolved in the platform's secret store; the extraction runs with"
              + " the source's public credentials only (spec 094, AC-2.1)");
    }
    if (secret.isEmpty()) {
      throw new ExtractFailedException(
          "The credential key '"
              + key
              + "' resolves to no secret in the platform's secret store (expected environment"
              + " variable "
              + EnvironmentSecretResolver.environmentVariableFor(key)
              + " holding a username:password secret); the extraction runs with the source's"
              + " public credentials only (spec 094, AC-2.1)");
    }
    return "Basic "
        + Base64.getEncoder().encodeToString(secret.get().getBytes(StandardCharsets.UTF_8));
  }

  /**
   * Runs the configured query against the source's public endpoint with the source's public
   * credentials and collects the kept labels per resource IRI, failing fast when the
   * distinct-resource bound is exceeded.
   */
  private static Map<String, List<Label>> fetch(Options options, SecretResolver secrets)
      throws ExtractFailedException {
    String authorization = authorizationOf(options, secrets);
    Map<String, List<Label>> labelsByResource = new TreeMap<>();
    try {
      // Builder and header setup sit inside the guarded path: an unchecked failure here is a setup
      // failure and is sanitized exactly like a query failure (review turn 1, finding 1).
      QueryExecutionHTTPBuilder builder =
          QueryExecutionHTTP.service(options.endpoint().toString())
              .timeout(options.timeout().toMillis(), TimeUnit.MILLISECONDS);
      builder.query(options.query());
      builder.httpHeader("Authorization", authorization);
      try (QueryExecution execution = builder.build()) {
        ResultSet rows = execution.execSelect();
        while (rows.hasNext()) {
          QuerySolution row = rows.next();
          Label label = keptLabel(row, options.languages());
          if (label == null) {
            continue;
          }
          String resource = row.get("resource").asResource().getURI();
          List<Label> labels = labelsByResource.computeIfAbsent(resource, key -> new ArrayList<>());
          if (!labels.contains(label)) {
            labels.add(label);
          }
          if (labelsByResource.size() > options.maxResources()) {
            throw new ExtractFailedException(
                "The source holds more than the bound of "
                    + options.maxResources()
                    + " resources per extract; narrow the configured query or raise the bound"
                    + " deliberately (spec 094, AC-2.3)");
          }
        }
      }
    } catch (ExtractFailedException e) {
      throw e;
    } catch (RuntimeException e) {
      throw queryFailure(options, e);
    }
    return labelsByResource;
  }

  /**
   * Maps any runtime query or setup failure to a report that names only the endpoint and, for an
   * HTTP response, its numeric status. The raw exception, its message and its cause are
   * deliberately not attached: Jena exception messages can embed the server's response body, and
   * neither that body nor any credential material may reach the refresh report or a stack trace
   * (review turn 1, finding 1).
   */
  private static ExtractFailedException queryFailure(Options options, RuntimeException failure) {
    Integer status = httpStatusOf(failure);
    if (status != null && (status == 401 || status == 403)) {
      return new ExtractFailedException(
          "The source endpoint "
              + options.endpoint()
              + " rejected the configured public credentials (HTTP "
              + status
              + "); check the credential key and its secret-store entry (spec 094, AC-2.1)");
    }
    if (status != null) {
      return new ExtractFailedException(
          "The source endpoint "
              + options.endpoint()
              + " could not be queried (HTTP "
              + status
              + ")");
    }
    return new ExtractFailedException(
        "The source endpoint " + options.endpoint() + " could not be queried");
  }

  /**
   * The HTTP status code in the cause chain of a query failure, or {@code null} when there is none.
   */
  private static Integer httpStatusOf(Throwable e) {
    for (Throwable cause = e; cause != null; cause = cause.getCause()) {
      if (cause instanceof QueryExceptionHTTP http) {
        return http.getStatusCode();
      }
      if (cause instanceof HttpException http) {
        return http.getStatusCode();
      }
      if (cause.getCause() == cause) {
        break;
      }
    }
    return null;
  }

  /**
   * The label of one result row, or {@code null} when the row falls outside the extract contract:
   * the resource must be an IRI, the predicate one of the three label predicates, and the label a
   * literal in a kept language or untagged.
   */
  private static Label keptLabel(QuerySolution row, Set<String> languages) {
    RDFNode resource = row.get("resource");
    RDFNode predicate = row.get("predicate");
    RDFNode label = row.get("label");
    if (resource == null || !resource.isURIResource()) {
      return null;
    }
    if (predicate == null || !predicate.isURIResource()) {
      return null;
    }
    if (!LABEL_PROPERTIES.contains(predicate.asResource().getURI())) {
      return null;
    }
    if (label == null || !label.isLiteral()) {
      return null;
    }
    Literal literal = label.asLiteral();
    String language = literal.getLanguage() == null ? "" : literal.getLanguage();
    if (!language.isEmpty() && !languages.contains(language)) {
      return null;
    }
    return new Label(predicate.asResource().getURI(), literal.getString(), language);
  }

  /**
   * The extract as sorted, diff-readable Turtle (ADR 0021, decision 4): a header recording the
   * source tenant, source endpoint and retrieval date, then one triple per line, sorted by subject
   * IRI, predicate IRI, language tag (untagged first) and label text, so two refreshes of unchanged
   * data produce byte-identical files apart from the retrieval date.
   */
  private static String serialize(
      Options options, Map<String, List<Label>> labelsByResource, Clock clock) {
    StringBuilder out = new StringBuilder();
    out.append("# Cross-domain label extract (feature 094 phase 1, ADR 0122; format of ADR 0021,")
        .append(" decision 4).\n");
    out.append("# Source tenant: ")
        .append(options.sourceTenant() == null ? "(unnamed)" : options.sourceTenant())
        .append('\n');
    out.append("# Source endpoint: ").append(options.sourceEndpoint()).append('\n');
    out.append("# Retrieved: ").append(Instant.now(clock)).append('\n');
    out.append("# Resources: ")
        .append(labelsByResource.size())
        .append(", bound: ")
        .append(options.maxResources())
        .append('\n');
    List<Map.Entry<String, Label>> entries = new ArrayList<>();
    labelsByResource.forEach(
        (resource, labels) -> labels.forEach(label -> entries.add(Map.entry(resource, label))));
    entries.sort(
        Comparator.comparing(Map.Entry<String, Label>::getKey)
            .thenComparing(entry -> entry.getValue().predicate())
            .thenComparing(entry -> entry.getValue().language())
            .thenComparing(entry -> entry.getValue().text()));
    entries.forEach(entry -> out.append(tripleLine(entry.getKey(), entry.getValue())).append('\n'));
    return out.toString();
  }

  /** One triple line of the extract. */
  private static String tripleLine(String resource, Label label) {
    StringBuilder line = new StringBuilder();
    line.append('<').append(resource).append("> <").append(label.predicate()).append("> ");
    line.append('"').append(escape(label.text())).append('"');
    if (!label.language().isEmpty()) {
      line.append('@').append(label.language());
    }
    return line.append(" .").toString();
  }

  /** Escapes a literal for Turtle: backslash, quote and the control characters. */
  private static String escape(String text) {
    StringBuilder out = new StringBuilder(text.length() + 8);
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      switch (c) {
        case '\\' -> out.append("\\\\");
        case '"' -> out.append("\\\"");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        default -> out.append(c);
      }
    }
    return out.toString();
  }

  /**
   * Writes the extract through a temporary file in the same directory and a mandatory {@code
   * ATOMIC_MOVE} with {@code REPLACE_EXISTING}. An unsupported atomic move or any other {@link
   * IOException} deletes the temporary file and wraps the original exception, so the previous
   * extract is never replaced by a non-atomic fallback (AC-2.4, product owner decision "Stop met
   * fout").
   */
  private static void writeAtomically(Path out, String turtle) throws ExtractFailedException {
    Path absolute = out.toAbsolutePath();
    Path parent = absolute.getParent();
    if (parent == null) {
      throw new ExtractFailedException("The output path has no parent directory: " + out);
    }
    Path temporary = null;
    try {
      Files.createDirectories(parent);
      temporary = Files.createTempFile(parent, absolute.getFileName().toString(), ".tmp");
      Files.writeString(temporary, turtle, StandardCharsets.UTF_8);
      Files.move(
          temporary, absolute, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException e) {
      if (temporary != null) {
        try {
          Files.deleteIfExists(temporary);
        } catch (IOException ignored) {
          // The temporary file is lost at worst; the previous extract is untouched either way.
        }
      }
      throw new ExtractFailedException(
          "The extract could not be written to " + out + ": " + e.getMessage(), e);
    }
  }
}
