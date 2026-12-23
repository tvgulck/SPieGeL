package be.vlaanderen.omgeving.spiegel.adapter.out.csv.repository;

import be.vlaanderen.omgeving.spiegel.adapter.out.csv.CsvTable;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.Literal;
import org.apache.commons.rdf.api.RDF;
import org.apache.commons.rdf.simple.SimpleRDF;

/**
 * ResourceRepository that publishes a read-only CSV file as Linked Data through a declarative
 * column-to-predicate mapping (feature 043, FR-DS-02, phase 1; feature 050, phase 2).
 *
 * <p>The {@code subject-template} (e.g. {@code https://example.org/id/{col1}}) renders the subject
 * IRI of every row: each {@code {column}} placeholder is replaced by the row's cell value. Every
 * non-empty cell of a mapped column becomes a triple with the configured predicate: a literal,
 * optionally typed with a datatype or tagged with a language, or — when the mapping's {@code iri}
 * flag is set (feature 050) — an IRI resource whose IRI is the cell value as-is. Rows are indexed
 * by their rendered subject IRI when the file is loaded into memory (see {@link CsvTable}); a query
 * looks the requested resource IRI up in that index, so an unknown id answers {@link
 * Optional#empty()} and the web layer turns it into the usual 404.
 *
 * <p>Phase 1 read the file once, at construction time. Feature 050 adds an opt-in {@code
 * reloadSeconds}: when set, a query first stats the file (at most once every {@code reloadSeconds}
 * seconds; {@code 0} stats on every query) and re-reads and re-indexes it when its modification
 * time changed, so edits appear without a restart. {@code null} keeps the read-once-at-boot
 * behaviour exactly. Reload requires a file-based location; a {@code classpath:} location with
 * reload configured fails fast at boot. Several rows that render the same subject merge their
 * triples into one description.
 */
public class CsvResourceRepository implements ResourceRepository {

  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^}]+)\\}");

  private final List<CsvColumnMapping> columns;
  private final URI url;
  private final String subjectTemplate;
  private final Integer reloadSeconds;
  private final Path reloadPath;
  private final RDF rdf = new SimpleRDF();

  private volatile Map<String, List<Map<String, String>>> rowsBySubject;
  private volatile FileTime lastModified;
  private volatile long lastCheckNanos;

  /**
   * Loads the CSV file once and indexes its rows by rendered subject IRI; no reload (phase 1
   * behaviour).
   *
   * @param url the location of the CSV file (a file path or a {@code classpath:} location)
   * @param subjectTemplate the subject IRI template with {@code {column}} placeholders
   * @param columns the column-to-predicate mappings
   * @throws SourceException when the file cannot be read, the template is missing, or the template
   *     refers to a column the file does not have
   */
  public CsvResourceRepository(URI url, String subjectTemplate, List<CsvColumnMapping> columns) {
    this(url, subjectTemplate, columns, null);
  }

  /**
   * Loads the CSV file and indexes its rows by rendered subject IRI, optionally reloading the file
   * when it changes (feature 050).
   *
   * @param url the location of the CSV file (a file path or a {@code classpath:} location)
   * @param subjectTemplate the subject IRI template with {@code {column}} placeholders
   * @param columns the column-to-predicate mappings
   * @param reloadSeconds the minimum number of seconds between modification checks; {@code 0}
   *     checks on every query; {@code null} reads the file once, at boot
   * @throws SourceException when the file cannot be read, the template is missing or refers to an
   *     unknown column, a predicate or datatype in the mapping is not a valid absolute IRI, or
   *     reload is configured for a {@code classpath:} location or with a negative value
   */
  public CsvResourceRepository(
      URI url, String subjectTemplate, List<CsvColumnMapping> columns, Integer reloadSeconds) {
    this.columns = columns != null ? List.copyOf(columns) : List.of();
    checkMappingIris(this.columns);
    if (reloadSeconds != null && reloadSeconds < 0) {
      throw new SourceException("The CSV data source has a negative reload-seconds.", null);
    }
    this.url = url;
    this.subjectTemplate = subjectTemplate;
    this.reloadSeconds = reloadSeconds;
    // The load fails fast on a missing or unreadable file, before the reload check below.
    this.rowsBySubject = index(CsvTable.load(url), subjectTemplate);
    this.reloadPath = reloadSeconds != null ? reloadPath(url) : null;
    this.lastModified = reloadPath != null ? stat(reloadPath) : null;
    this.lastCheckNanos = System.nanoTime();
  }

  /**
   * Fails fast on a predicate or datatype IRI in the mapping configuration that is not a valid
   * absolute IRI (feature 050): a typo stops the boot instead of failing every request later.
   */
  private static void checkMappingIris(List<CsvColumnMapping> columns) {
    for (CsvColumnMapping mapping : columns) {
      checkIri(mapping.predicate(), "A CSV column mapping predicate");
      checkIri(mapping.datatype(), "A CSV column mapping datatype");
    }
  }

  private static void checkIri(String value, String what) {
    if (value == null || value.isBlank()) {
      return;
    }
    URI uri;
    try {
      uri = new URI(value);
    } catch (URISyntaxException e) {
      throw new SourceException(what + " '" + value + "' is not a valid IRI.", e);
    }
    if (!uri.isAbsolute()) {
      throw new SourceException(what + " '" + value + "' is not an absolute IRI.", null);
    }
  }

  /** The file to stat for the reload check; refuses a {@code classpath:} location (feature 050). */
  private static Path reloadPath(URI url) {
    try {
      Path path = CsvTable.filePath(url);
      if (path == null) {
        throw new SourceException(
            "Reload is not supported for a classpath: CSV data source; use a file path.", null);
      }
      return path;
    } catch (IOException e) {
      throw new SourceException("The CSV data source has an unsupported url scheme.", e);
    }
  }

  private static FileTime stat(Path path) {
    try {
      return Files.getLastModifiedTime(path);
    } catch (IOException e) {
      throw new SourceException("The CSV data source could not be inspected.", e);
    }
  }

  private static Map<String, List<Map<String, String>>> index(
      CsvTable table, String subjectTemplate) {
    if (subjectTemplate == null || subjectTemplate.isBlank()) {
      throw new SourceException("The CSV data source has no subject-template.", null);
    }
    Matcher placeholders = PLACEHOLDER.matcher(subjectTemplate);
    while (placeholders.find()) {
      String name = placeholders.group(1);
      if (!table.header().contains(name)) {
        throw new SourceException(
            "The subject-template refers to unknown column {" + name + "}.", null);
      }
    }
    Map<String, List<Map<String, String>>> index = new LinkedHashMap<>();
    for (Map<String, String> row : table.rows()) {
      index.computeIfAbsent(render(subjectTemplate, row), key -> new ArrayList<>()).add(row);
    }
    return index;
  }

  /** Replaces every {@code {column}} placeholder of the template by the row's cell value. */
  static String render(String subjectTemplate, Map<String, String> row) {
    Matcher matcher = PLACEHOLDER.matcher(subjectTemplate);
    StringBuilder subject = new StringBuilder();
    while (matcher.find()) {
      String value = row.get(matcher.group(1));
      matcher.appendReplacement(subject, Matcher.quoteReplacement(value != null ? value : ""));
    }
    matcher.appendTail(subject);
    return subject.toString();
  }

  /**
   * The current index: the boot index when reload is disabled, otherwise the boot index re-read
   * when the file's modification time changed since the last check (feature 050). A failed reload
   * propagates as a {@link SourceException} and is retried on the next check.
   */
  private Map<String, List<Map<String, String>>> currentIndex() {
    if (reloadSeconds == null) {
      return rowsBySubject;
    }
    long now = System.nanoTime();
    if (now - lastCheckNanos < reloadSeconds * 1_000_000_000L) {
      return rowsBySubject;
    }
    lastCheckNanos = now;
    FileTime modified = stat(reloadPath);
    if (modified.equals(lastModified)) {
      return rowsBySubject;
    }
    Map<String, List<Map<String, String>>> reloaded = index(CsvTable.load(url), subjectTemplate);
    rowsBySubject = reloaded;
    lastModified = modified;
    return reloaded;
  }

  @Override
  public Optional<Graph> findByResource(
      UserContext userContext, SpResource spResource, Profile profile) {
    // Same resource IRI as the SPARQL endpoint adapter builds (feature 001).
    String uri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
    List<Map<String, String>> rows = currentIndex().get(uri);
    if (rows == null || rows.isEmpty()) {
      return Optional.empty();
    }
    Graph graph = rdf.createGraph();
    IRI subject = rdf.createIRI(uri);
    for (Map<String, String> row : rows) {
      for (CsvColumnMapping mapping : columns) {
        if (mapping.predicate() == null) {
          continue;
        }
        String value = row.get(mapping.column());
        if (mapping.iri()) {
          // Feature 050: the cell value is an absolute IRI as-is; a blank cell yields no triple.
          if (value == null || value.isBlank()) {
            continue;
          }
          graph.add(subject, rdf.createIRI(mapping.predicate()), rdf.createIRI(value));
        } else {
          if (value == null || value.isEmpty()) {
            continue;
          }
          graph.add(subject, rdf.createIRI(mapping.predicate()), literal(value, mapping));
        }
      }
    }
    return graph.size() > 0 ? Optional.of(graph) : Optional.empty();
  }

  /** The cell value as a literal: language-tagged, typed, or a plain string literal. */
  private Literal literal(String value, CsvColumnMapping mapping) {
    if (mapping.language() != null && !mapping.language().isBlank()) {
      return rdf.createLiteral(value, mapping.language());
    }
    if (mapping.datatype() != null && !mapping.datatype().isBlank()) {
      return rdf.createLiteral(value, rdf.createIRI(mapping.datatype()));
    }
    return rdf.createLiteral(value);
  }
}
