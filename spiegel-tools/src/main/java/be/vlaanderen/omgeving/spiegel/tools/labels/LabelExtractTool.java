package be.vlaanderen.omgeving.spiegel.tools.labels;

import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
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
 *        [--max-resources &lt;n&gt;] [--source-tenant &lt;id&gt;] [--source-endpoint &lt;url&gt;]
 *        [--languages &lt;en,nl&gt;] [--timeout-seconds &lt;n&gt;]
 * </pre>
 *
 * The configured query projects exactly {@code ?resource ?predicate ?label} and should carry its
 * own {@code LIMIT} as defence in depth; the tool enforces the label predicates, the languages and
 * the resource bound itself. The tool is anonymous: phase 1 extracts public labels only.
 *
 * <p>Exit codes: {@code 0} success (a one-line report on stdout), {@code 1} usage error, {@code 2}
 * extraction failure (the report on stderr names the failure; the previous extract stays
 * untouched).
 */
public final class LabelExtractTool {

  private static final String USAGE =
      "usage: LabelExtractTool --endpoint <url> --query-file <file> --out <file>"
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
      LabelExtractor.Result result = LabelExtractor.run(options);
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
    } catch (ExtractFailedException e) {
      err.println("Label extract failed: " + e.getMessage());
      return 2;
    }
  }

  /** The parsed command line, before the query file is read. */
  private record Parsed(
      URI endpoint,
      Path queryFile,
      Path out,
      int maxResources,
      String sourceTenant,
      URI sourceEndpoint,
      Set<String> languages,
      Duration timeout) {}

  private static Parsed parse(String[] args) {
    URI endpoint = null;
    Path queryFile = null;
    Path out = null;
    int maxResources = LabelExtractor.DEFAULT_MAX_RESOURCES;
    String sourceTenant = null;
    URI sourceEndpoint = null;
    Set<String> languages = LabelExtractor.DEFAULT_LANGUAGES;
    Duration timeout = LabelExtractor.DEFAULT_TIMEOUT;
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
    return new Parsed(
        endpoint, queryFile, out, maxResources, sourceTenant, sourceEndpoint, languages, timeout);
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
    return new LabelExtractor.Options(
        parsed.endpoint(),
        query,
        parsed.out(),
        parsed.maxResources(),
        parsed.sourceTenant(),
        parsed.sourceEndpoint(),
        parsed.languages(),
        parsed.timeout());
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
