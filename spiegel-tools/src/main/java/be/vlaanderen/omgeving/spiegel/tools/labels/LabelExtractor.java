package be.vlaanderen.omgeving.spiegel.tools.labels;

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
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QuerySolution;
import org.apache.jena.query.ResultSet;
import org.apache.jena.rdf.model.Literal;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.sparql.exec.http.QueryExecutionHTTP;

/**
 * The cross-domain label extraction of feature 094 phase 1 (ADR 0122, spec 094 story 2): runs one
 * configured, bounded {@code SELECT} against the source tenant's <b>public</b> endpoint and writes
 * a sorted, diff-readable Turtle extract ahead of time — never while a request is handled
 * (NFR-SEC-06). The extract is an ordinary {@code label-sources.files} entry consumed by the
 * existing {@code VocabularyLabels}; this tool changes no runtime code.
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
 *   <li>the output is written atomically — on any failure the previous extract stays untouched and
 *       the failure is reported (AC-2.4).
 * </ul>
 *
 * <p>The tool is anonymous on purpose: phase 1 extracts public labels only (NFR-SEC-02,
 * NFR-SEC-07), so it accepts no credentials. Authenticated extraction is a decision of its own.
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

  /** The options of one extraction run. */
  public record Options(
      URI endpoint,
      String query,
      Path out,
      int maxResources,
      String sourceTenant,
      URI sourceEndpoint,
      Set<String> languages,
      Duration timeout) {

    public Options {
      if (maxResources < 1) {
        maxResources = DEFAULT_MAX_RESOURCES;
      }
      languages =
          languages == null || languages.isEmpty() ? DEFAULT_LANGUAGES : Set.copyOf(languages);
      timeout = timeout == null ? DEFAULT_TIMEOUT : timeout;
      sourceEndpoint = sourceEndpoint == null ? endpoint : sourceEndpoint;
    }
  }

  /** The report of a successful extraction. */
  public record Result(int resources, int labels, Path written) {}

  /** One kept label of a resource: its predicate, text and language tag ("" when untagged). */
  private record Label(String predicate, String text, String language) {}

  /**
   * Runs the extraction and writes the extract atomically.
   *
   * @throws ExtractFailedException when the source cannot be queried, the result violates the
   *     extract contract or the bound, or the output cannot be written; the previous extract at
   *     {@code out} is left untouched in every case
   */
  public static Result run(Options options) throws ExtractFailedException {
    return run(options, Clock.systemUTC());
  }

  /** Runs the extraction with a given clock (the retrieval date of the header), for tests. */
  public static Result run(Options options, Clock clock) throws ExtractFailedException {
    Map<String, List<Label>> labelsByResource = fetch(options);
    String turtle = serialize(options, labelsByResource, clock);
    writeAtomically(options.out(), turtle);
    int labels = labelsByResource.values().stream().mapToInt(List::size).sum();
    return new Result(labelsByResource.size(), labels, options.out());
  }

  /**
   * Runs the configured query against the source's public endpoint and collects the kept labels per
   * resource IRI, failing fast when the distinct-resource bound is exceeded.
   */
  private static Map<String, List<Label>> fetch(Options options) throws ExtractFailedException {
    Map<String, List<Label>> labelsByResource = new TreeMap<>();
    try (QueryExecution execution =
        QueryExecutionHTTP.service(options.endpoint().toString())
            .query(options.query())
            .timeout(options.timeout().toMillis(), TimeUnit.MILLISECONDS)
            .build()) {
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
    } catch (ExtractFailedException e) {
      throw e;
    } catch (RuntimeException e) {
      throw new ExtractFailedException(
          "The source endpoint " + options.endpoint() + " could not be queried: " + e.getMessage(),
          e);
    }
    return labelsByResource;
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
   * Writes the extract atomically: a temporary file in the same directory, moved over the target
   * only when the whole extract is written, so a failed refresh never touches the previous extract
   * (AC-2.4).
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
      try {
        Files.move(
            temporary,
            absolute,
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING);
      } catch (java.nio.file.AtomicMoveNotSupportedException e) {
        Files.move(temporary, absolute, StandardCopyOption.REPLACE_EXISTING);
      }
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
