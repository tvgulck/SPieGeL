package be.vlaanderen.omgeving.spiegel.tools.labels;

import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The command line of the cross-domain label extraction tool (feature 094 phase 1, ADR 0122, spec
 * 094 story 2). Runs one configured, bounded {@code SELECT} against the source tenant's public
 * endpoint and writes the sorted Turtle extract atomically; a scheduled CI job in the configuration
 * repository invokes it and opens the reviewed merge request (see <a
 * href="https://milieuinfo.github.io/SPieGeL/how-to/label-extract-ci-job/">the operator guide</a>).
 *
 * <pre>
 * usage: LabelExtractTool --endpoint &lt;url&gt; --query-file &lt;file&gt; --out &lt;file&gt;
 *        --config &lt;file&gt; --source &lt;name&gt;
 *        [--credential-key &lt;key&gt;]
 *        [--max-resources &lt;n&gt;] [--source-tenant &lt;id&gt;] [--source-endpoint &lt;url&gt;]
 *        [--languages &lt;en,nl&gt;] [--timeout-seconds &lt;n&gt;]
 * </pre>
 *
 * The configured query projects exactly {@code ?resource ?predicate ?label} and should carry its
 * own {@code LIMIT} as defence in depth; the tool enforces the label predicates, the languages and
 * the resource bound itself. The tool runs with the source's <b>public</b> credentials only (spec
 * 094, AC-2.1), resolved from the <b>reviewed</b> data-source configuration rather than from an
 * arbitrary raw key name (product owner follow-up choice "Koppel aan bronconfiguratie"): {@code
 * --config} names the reviewed YAML and {@code --source} the data source under {@code
 * spiegel.data-sources}, whose public credential key is {@code level-credential-keys.PUBLIC} when
 * present, otherwise the source {@code credential-key} fallback — the runtime's exact semantics
 * (FR-AC-03, ADR 0047), read with the existing Spring binding of spiegel-bootstrap (ADR 0026,
 * decision 2). The key resolves through the platform's secret-store convention (ADR 0028, decision
 * 6; {@code SPIEGEL_SECRET_<KEY>}) — never the secret itself. An unknown source, a source without a
 * public key, a malformed configuration, or a {@code --credential-key} that does not match the
 * resolved public key is rejected before any HTTP request, so an internal or level key cannot be
 * passed directly. There is no anonymous fallback.
 *
 * <p>Exit codes: {@code 0} success (a one-line report on stdout); {@code 1} CLI, binding, reviewed
 * source, public-key, credential-guard or endpoint errors (including an unreadable or malformed
 * configuration, an unknown source, a missing public key or a guard/endpoint mismatch — all before
 * any HTTP request); {@code 2} extraction or setup failures, including an absent or blank secret, a
 * source/query failure and a write failure. The target filesystem must support {@code ATOMIC_MOVE}:
 * an unsupported atomic move is exit {@code 2}, deletes the temporary file and leaves the previous
 * extract untouched; there is no non-atomic fallback.
 */
public final class LabelExtractTool {

  private static final String USAGE =
      "usage: LabelExtractTool --endpoint <url> --query-file <file> --out <file>"
          + " --config <file> --source <name>"
          + " [--credential-key <key>]"
          + " [--max-resources <n>] [--source-tenant <id>] [--source-endpoint <url>]"
          + " [--languages <en,nl>] [--timeout-seconds <n>]";

  private LabelExtractTool() {}

  public static void main(String[] args) {
    int code = run(args, System.out, System.err);
    if (code != 0) {
      System.exit(code);
    }
  }

  /** Runs the tool; separated from {@link #main(String[])} so tests can call it directly. */
  static int run(String[] args, PrintStream out, PrintStream err) {
    return run(args, out, err, new EnvironmentSecretResolver());
  }

  /**
   * Runs the tool with a given secret resolver, for tests; the command line uses the platform's
   * environment-based {@link EnvironmentSecretResolver}.
   */
  static int run(String[] args, PrintStream out, PrintStream err, SecretResolver secrets) {
    try {
      return runGuarded(args, out, err, secrets);
    } catch (RuntimeException e) {
      // No unchecked failure escapes the command line (review turn 1, finding 1): the report is
      // generic and carries no exception message or stack trace that could expose server bodies or
      // credential material. The previous extract stays untouched — a failed run never reaches the
      // atomic move.
      err.println(
          "Label extract failed: an unexpected error occurred; no details are reported that could"
              + " expose credentials, and the previous extract stays untouched");
      return 2;
    }
  }

  private static int runGuarded(
      String[] args, PrintStream out, PrintStream err, SecretResolver secrets) {
    Parsed parsed;
    try {
      parsed = parse(args);
    } catch (IllegalArgumentException e) {
      err.println("Label extract: " + e.getMessage());
      err.println(USAGE);
      return 1;
    }
    LabelExtractor.Options options;
    try {
      options = toOptions(parsed);
    } catch (IllegalArgumentException | IOException e) {
      err.println("Label extract: " + e.getMessage());
      return 1;
    }
    try {
      // Config-aware execution entry: configuration is enforced inside LabelExtractor (review turn
      // 2, finding 1), before any HTTP request.
      LabelExtractor.Result result =
          LabelExtractor.run(
              parsed.configFile(), parsed.source(), options, Clock.systemUTC(), secrets);
      out.println(
          "Wrote "
              + result.written()
              + ": "
              + result.resources()
              + " resources, "
              + result.labels()
              + " labels from "
              + options.endpoint());
      return 0;
    } catch (IllegalArgumentException e) {
      // Configuration/validation/guard/endpoint error, reported before any HTTP request.
      err.println("Label extract: " + e.getMessage());
      return 1;
    } catch (ExtractFailedException e) {
      err.println("Label extract failed: " + e.getMessage());
      return 2;
    }
  }

  /** The parsed command line, before the query file and the reviewed configuration are read. */
  private record Parsed(
      URI endpoint,
      Path queryFile,
      Path out,
      int maxResources,
      String sourceTenant,
      URI sourceEndpoint,
      Set<String> languages,
      Duration timeout,
      String credentialKey,
      Path configFile,
      String source) {}

  private static Parsed parse(String[] args) {
    URI endpoint = null;
    Path queryFile = null;
    Path out = null;
    int maxResources = LabelExtractor.DEFAULT_MAX_RESOURCES;
    String sourceTenant = null;
    URI sourceEndpoint = null;
    Set<String> languages = LabelExtractor.DEFAULT_LANGUAGES;
    Duration timeout = LabelExtractor.DEFAULT_TIMEOUT;
    String credentialKey = null;
    Path configFile = null;
    String source = null;
    for (int i = 0; i < args.length; i++) {
      String arg = args[i];
      String value = i + 1 < args.length ? args[i + 1] : null;
      switch (arg) {
        case "--endpoint" -> {
          endpoint = uri(value, arg);
          i++;
        }
        case "--query-file" -> {
          queryFile = path(value, arg);
          i++;
        }
        case "--out" -> {
          out = path(value, arg);
          i++;
        }
        case "--max-resources" -> {
          maxResources = integer(value, arg);
          i++;
        }
        case "--source-tenant" -> {
          sourceTenant = required(value, arg);
          i++;
        }
        case "--source-endpoint" -> {
          sourceEndpoint = uri(value, arg);
          i++;
        }
        case "--languages" -> {
          languages = languages(value, arg);
          i++;
        }
        case "--timeout-seconds" -> {
          timeout = Duration.ofSeconds(integer(value, arg));
          i++;
        }
        case "--credential-key" -> {
          credentialKey = required(value, arg);
          i++;
        }
        case "--config" -> {
          configFile = path(value, arg);
          i++;
        }
        case "--source" -> {
          source = required(value, arg);
          i++;
        }
        default -> throw new IllegalArgumentException("unknown argument: " + arg);
      }
    }
    if (endpoint == null) {
      throw new IllegalArgumentException("--endpoint is required");
    }
    if (queryFile == null) {
      throw new IllegalArgumentException("--query-file is required");
    }
    if (out == null) {
      throw new IllegalArgumentException("--out is required");
    }
    if (configFile == null) {
      throw new IllegalArgumentException(
          "--config is required: the public credential is resolved from the reviewed data-source"
              + " configuration, not from an arbitrary raw key name (spec 094, AC-2.1)");
    }
    if (source == null) {
      throw new IllegalArgumentException(
          "--source is required: it names the data source under spiegel.data-sources whose public"
              + " credential key is resolved");
    }
    return new Parsed(
        endpoint,
        queryFile,
        out,
        maxResources,
        sourceTenant,
        sourceEndpoint,
        languages,
        timeout,
        credentialKey,
        configFile,
        source);
  }

  private static LabelExtractor.Options toOptions(Parsed parsed) throws IOException {
    String query = Files.readString(parsed.queryFile());
    for (String variable : new String[] {"?resource", "?predicate", "?label"}) {
      if (!query.contains(variable)) {
        throw new IllegalArgumentException(
            "the configured query must project "
                + variable
                + " (contract: ?resource ?predicate ?label)");
      }
    }
    if (!query.toUpperCase(java.util.Locale.ROOT).contains("SELECT")) {
      throw new IllegalArgumentException("the configured query must be a SELECT");
    }
    // The credential key is resolved from the reviewed configuration inside LabelExtractor's
    // config-aware entry (review turn 2, finding 1); here the raw --credential-key is carried only
    // as the optional guard that entry checks.
    return new LabelExtractor.Options(
        parsed.endpoint(),
        query,
        parsed.out(),
        parsed.maxResources(),
        parsed.sourceTenant(),
        parsed.sourceEndpoint(),
        parsed.languages(),
        parsed.timeout(),
        parsed.credentialKey());
  }

  private static String required(String value, String arg) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(arg + " requires a value");
    }
    return value;
  }

  private static URI uri(String value, String arg) {
    try {
      return URI.create(required(value, arg));
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(arg + " is not a valid URI: " + value);
    }
  }

  private static Path path(String value, String arg) {
    return Path.of(required(value, arg));
  }

  private static int integer(String value, String arg) {
    try {
      return Integer.parseInt(required(value, arg));
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException(arg + " is not an integer: " + value);
    }
  }

  private static Set<String> languages(String value, String arg) {
    Set<String> languages = new LinkedHashSet<>();
    for (String language : required(value, arg).split(",")) {
      String trimmed = language.trim();
      if (!trimmed.isEmpty()) {
        languages.add(trimmed);
      }
    }
    if (languages.isEmpty()) {
      throw new IllegalArgumentException(arg + " names no language");
    }
    return languages;
  }
}
