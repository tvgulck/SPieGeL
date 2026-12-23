package be.vlaanderen.omgeving.spiegel.adapter.out.csv.repository;

import be.vlaanderen.omgeving.spiegel.adapter.out.csv.CsvReader;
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
 * column-to-predicate mapping (feature 043, FR-DS-02, phase 1; feature 050, phase 2; feature 065,
 * phase 3).
 *
 * <p>The {@code subject-template} (e.g. {@code https://example.org/id/{col1}}) renders the subject
 * IRI of every row: each {@code {column}} placeholder is replaced by the row's cell value. Every
 * non-empty cell of a mapped column becomes a triple with the configured predicate: a literal,
 * optionally typed with a datatype or tagged with a language, or — when the mapping's {@code iri}
 * flag is set (feature 050) — an IRI resource whose IRI is the cell value as-is. Several rows that
 * render the same subject merge their triples into one description; an unknown id answers {@link
 * Optional#empty()} and the web layer turns it into the usual 404.
 *
 * <p>How the rows are read depends on the file size (feature 065). A file with at most {@link
 * CsvTable#DEFAULT_MAX_IN_MEMORY_ROWS} data rows is indexed by its rendered subject IRI when it is
 * loaded into memory (see {@link CsvTable}); a query looks the requested resource IRI up in that
 * index — built exactly like the SPARQL endpoint adapter builds it. A larger file is never held in
 * memory: the boot pass still parses it once (so a missing, unreadable or unparseable file still
 * fails fast), but retains no rows, and every query streams the file through {@link CsvReader},
 * converting only the rows that render the requested subject IRI. Both paths share one triple
 * conversion, so a streamed source answers exactly what an in-memory index would.
 *
 * <p>Phase 1 read the file once, at construction time. Feature 050 adds an opt-in {@code
 * reloadSeconds}: when set, a query first stats the file (at most once every {@code reloadSeconds}
 * seconds; {@code 0} stats on every query) and re-reads and re-indexes it when its modification
 * time changed, so edits appear without a restart. {@code null} keeps the read-once-at-boot
 * behaviour exactly. Reload requires a file-based location; a {@code classpath:} location with
 * reload configured fails fast at boot. The reload machinery serves the in-memory index only: a
 * streamed source re-reads the file on every query anyway, so its content is always current and
 * {@code reloadSeconds} does not throttle it.
 */
public class CsvResourceRepository implements ResourceRepository {

  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^}]+)\\}");

  private final List<CsvColumnMapping> columns;
  private final URI url;
  private final String subjectTemplate;
  private final Integer reloadSeconds;
  private final int maxInMemoryRows;
  private final Path reloadPath;
  private final RDF rdf = new SimpleRDF();

  /**
   * The rows by rendered subject IRI, or {@code null} when the file exceeded {@link
   * #maxInMemoryRows} and queries stream it (feature 065).
   */
  private volatile Map<String, List<Map<String, String>>> rowsBySubject;

  private volatile FileTime lastModified;
  private volatile long lastCheckNanos;

  /**
   * Loads the CSV file once and indexes its rows by rendered subject IRI; no reload (phase 1
   * behaviour). A file above {@link CsvTable#DEFAULT_MAX_IN_MEMORY_ROWS} data rows is streamed per
   * query instead (feature 065).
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
   * when it changes (feature 050). A file above {@link CsvTable#DEFAULT_MAX_IN_MEMORY_ROWS} data
   * rows is streamed per query instead (feature 065).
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
    this(url, subjectTemplate, columns, reloadSeconds, CsvTable.DEFAULT_MAX_IN_MEMORY_ROWS);
  }

  /**
   * Loads the CSV file with an explicit in-memory threshold (feature 065): at most {@code
   * maxInMemoryRows} data rows are indexed in memory; a larger file is streamed per query. This
   * overload is module-local — the bootstrap wiring uses the constructors above, which apply {@link
   * CsvTable#DEFAULT_MAX_IN_MEMORY_ROWS}.
   *
   * @param url the location of the CSV file (a file path or a {@code classpath:} location)
   * @param subjectTemplate the subject IRI template with {@code {column}} placeholders
   * @param columns the column-to-predicate mappings
   * @param reloadSeconds the minimum number of seconds between modification checks; {@code 0}
   *     checks on every query; {@code null} reads the file once, at boot
   * @param maxInMemoryRows the maximum number of data rows held in memory; {@code 0} always streams
   * @throws SourceException when the file cannot be read, the template is missing or refers to an
   *     unknown column, a predicate or datatype in the mapping is not a valid absolute IRI, reload
   *     is configured for a {@code classpath:} location or with a negative value, or {@code
   *     maxInMemoryRows} is negative
   */
  public CsvResourceRepository(
      URI url,
      String subjectTemplate,
      List<CsvColumnMapping> columns,
      Integer reloadSeconds,
      int maxInMemoryRows) {
    this.columns = columns != null ? List.copyOf(columns) : List.of();
    checkMappingIris(this.columns);
    if (reloadSeconds != null && reloadSeconds < 0) {
      throw new SourceException("The CSV data source has a negative reload-seconds.", null);
    }
    this.url = url;
    this.subjectTemplate = subjectTemplate;
    this.reloadSeconds = reloadSeconds;
    this.maxInMemoryRows = maxInMemoryRows;
    // The load fails fast on a missing or unreadable file, before the template check below.
    CsvTable table = CsvTable.load(url, maxInMemoryRows);
    validateSubjectTemplate(table.header(), subjectTemplate);
    // Feature 065: a file above the threshold is not materialised; queries stream it (null index).
    this.rowsBySubject = table.materialised() ? indexRows(table, subjectTemplate) : null;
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

  /**
   * Fails fast on a missing subject-template or on a {@code {column}} placeholder that names a
   * column the file does not have — checked against the header in both read modes (feature 065).
   */
  private static void validateSubjectTemplate(List<String> header, String subjectTemplate) {
    if (subjectTemplate == null || subjectTemplate.isBlank()) {
      throw new SourceException("The CSV data source has no subject-template.", null);
    }
    Matcher placeholders = PLACEHOLDER.matcher(subjectTemplate);
    while (placeholders.find()) {
      String name = placeholders.group(1);
      if (!header.contains(name)) {
        throw new SourceException(
            "The subject-template refers to unknown column {" + name + "}.", null);
      }
    }
  }

  /** Indexes the materialised rows by their rendered subject IRI. */
  private static Map<String, List<Map<String, String>>> indexRows(
      CsvTable table, String subjectTemplate) {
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
   * when the file's modification time changed since the last check (feature 050); {@code null} when
   * the file is streamed per query (feature 065), in which case the reload machinery does not apply
   * — a streamed query reads the current file anyway. A failed reload propagates as a {@link
   * SourceException} and is retried on the next check.
   */
  private Map<String, List<Map<String, String>>> currentIndex() {
    if (rowsBySubject == null) {
      return null;
    }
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
    CsvTable table = CsvTable.load(url, maxInMemoryRows);
    validateSubjectTemplate(table.header(), subjectTemplate);
    // A reloaded file can grow beyond the threshold: the source flips to streaming (null index).
    Map<String, List<Map<String, String>>> reloaded =
        table.materialised() ? indexRows(table, subjectTemplate) : null;
    rowsBySubject = reloaded;
    lastModified = modified;
    return reloaded;
  }

  @Override
  public Optional<Graph> findByResource(
      UserContext userContext, SpResource spResource, Profile profile) {
    // Same resource IRI as the SPARQL endpoint adapter builds (feature 001).
    String uri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
    Map<String, List<Map<String, String>>> index = currentIndex();
    if (index == null) {
      // Feature 065: no in-memory index — stream the file for this query.
      return streamFind(uri);
    }
    List<Map<String, String>> rows = index.get(uri);
    if (rows == null || rows.isEmpty()) {
      return Optional.empty();
    }
    Graph graph = rdf.createGraph();
    IRI subject = rdf.createIRI(uri);
    for (Map<String, String> row : rows) {
      addTriples(graph, subject, row);
    }
    return graph.size() > 0 ? Optional.of(graph) : Optional.empty();
  }

  /**
   * Answers a query by streaming the whole file and converting only the rows that render the
   * requested subject IRI (feature 065) — the same conversion as the indexed path, so a streamed
   * source answers exactly what an in-memory index would, while memory stays bounded by the
   * matching rows instead of the file size. A read or parse failure propagates as a {@link
   * SourceException}.
   */
  private Optional<Graph> streamFind(String uri) {
    Graph graph = rdf.createGraph();
    IRI subject = rdf.createIRI(uri);
    CsvReader.stream(
        url,
        row -> {
          if (render(subjectTemplate, row).equals(uri)) {
            addTriples(graph, subject, row);
          }
        });
    return graph.size() > 0 ? Optional.of(graph) : Optional.empty();
  }

  /** Converts every non-empty mapped cell of one row into a triple; shared by both read paths. */
  private void addTriples(Graph graph, IRI subject, Map<String, String> row) {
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

  /**
   * Whether queries stream the file instead of serving an in-memory index (feature 065, ADR 0093):
   * {@code true} when the file exceeded the in-memory row threshold. Public since feature 071 (ADR
   * 0099) so the bootstrap's wiring tests and operational tooling can observe the mode, mirroring
   * {@code JsonResourceRepository.isStreaming()}.
   */
  public boolean isStreaming() {
    return rowsBySubject == null;
  }
}
