package be.vlaanderen.omgeving.spiegel.adapter.out.json.repository;

import be.vlaanderen.omgeving.spiegel.adapter.out.json.JsonReaderSettings;
import be.vlaanderen.omgeving.spiegel.adapter.out.json.JsonTable;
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
import tools.jackson.core.JsonPointer;
import tools.jackson.databind.JsonNode;

/**
 * ResourceRepository that publishes a read-only JSON file as Linked Data through a declarative
 * pointer-to-predicate mapping (feature 045, FR-DS-02, phase 1; feature 050, phase 2; feature 066,
 * ADR 0094).
 *
 * <p>The {@code rows-pointer} (e.g. {@code /items}) selects the array that holds the records. The
 * {@code subject-template} (e.g. {@code https://example.org/id/{/id}}) renders the subject IRI of
 * every record: each {@code {pointer}} placeholder is replaced by the record's value at that
 * JSONPointer. Every present, non-empty value node of a mapped pointer becomes a triple with the
 * configured predicate: a literal, optionally typed with a datatype or tagged with a language, or —
 * when the mapping's {@code iri} flag is set (feature 050) — an IRI resource whose IRI is the value
 * as-is. Records are indexed by their rendered subject IRI; a query looks the requested resource
 * IRI up in that index, so an unknown id answers {@link Optional#empty()} and the web layer turns
 * it into the usual 404.
 *
 * <p>Two reading strategies (feature 066, ADR 0094), chosen at construction through the
 * module-local {@link JsonReaderSettings}: the <strong>in-memory strategy</strong> holds every
 * record in the index (the phase-1 behaviour, kept for small files and small {@code classpath:}
 * resources), and the <strong>streaming strategy</strong> keeps only the byte offset of each record
 * in the index and seeks to the matching records on a query, so a large file never has to fit in
 * memory. Feature 075 (ADR 0103) extends the threshold to {@code classpath:} locations: a resource
 * above the threshold is spooled to a temporary file once, and the streaming strategy seeks in the
 * spool exactly as it would in a file. The port, the mapping and the wiring signatures are
 * unchanged; both strategies answer the same triples.
 *
 * <p>Phase 1 read the file once, at construction time. Feature 050 adds an opt-in {@code
 * reloadSeconds}: when set, a query first stats the file (at most once every {@code reloadSeconds}
 * seconds; {@code 0} stats on every query) and re-reads and re-indexes it when its modification
 * time changed, so edits appear without a restart. {@code null} keeps the read-once-at-boot
 * behaviour exactly. Reload requires a file-based location; a {@code classpath:} location with
 * reload configured fails fast at boot. Feature 075 (ADR 0103) converges the reload semantics with
 * the CSV source (ADR 0093): a reload re-evaluates the threshold while the source is in memory and
 * flips it to streaming when the file grew beyond it; a streaming source stays streaming until
 * reboot. With the streaming strategy the file is read at query time, so an edit that moves records
 * without a reload fails the query loudly (the fetched record no longer renders the requested
 * subject) instead of serving wrong triples silently. A pointer that holds an object or an array
 * yields no triple, and several records that render the same subject merge their triples into one
 * description.
 */
public class JsonResourceRepository implements ResourceRepository {

  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^}]+)\\}");

  private final List<JsonPointerMapping> mappings;
  private final URI url;
  private final String rowsPointer;
  private final String subjectTemplate;
  private final Integer reloadSeconds;
  private final Path reloadPath;
  private final JsonReaderSettings settings;

  /** Where the boot and reload streams read: the url, or the spool of a classpath: resource. */
  private final URI streamUrl;

  private final RDF rdf = new SimpleRDF();

  /** Whether queries stream the source; re-evaluated on a reload while in memory (feature 075). */
  private volatile boolean streaming;

  /**
   * The file to seek in when streaming: the source file itself, or the temporary spool of a {@code
   * classpath:} resource above the threshold (feature 075); {@code null} when read in memory.
   */
  private volatile Path sourcePath;

  private volatile RecordStore store;
  private volatile FileTime lastModified;
  private volatile long lastCheckNanos;

  /**
   * Loads the JSON file once and indexes its records by rendered subject IRI; no reload (phase 1
   * behaviour).
   *
   * @param url the location of the JSON file (a file path or a {@code classpath:} location)
   * @param rowsPointer the JSONPointer to the array holding the records, e.g. {@code /items}
   * @param subjectTemplate the subject IRI template with {@code {pointer}} placeholders
   * @param mappings the pointer-to-predicate mappings
   * @throws SourceException when the file cannot be read, a pointer is invalid, the rows pointer
   *     does not point to an array, or the template is missing
   */
  public JsonResourceRepository(
      URI url, String rowsPointer, String subjectTemplate, List<JsonPointerMapping> mappings) {
    this(url, rowsPointer, subjectTemplate, mappings, null);
  }

  /**
   * Loads the JSON file and indexes its records by rendered subject IRI, optionally reloading the
   * file when it changes (feature 050), with the module-local reader settings resolved from the
   * system property, the environment or the documented default (feature 066).
   *
   * @param url the location of the JSON file (a file path or a {@code classpath:} location)
   * @param rowsPointer the JSONPointer to the array holding the records, e.g. {@code /items}
   * @param subjectTemplate the subject IRI template with {@code {pointer}} placeholders
   * @param mappings the pointer-to-predicate mappings
   * @param reloadSeconds the minimum number of seconds between modification checks; {@code 0}
   *     checks on every query; {@code null} reads the file once, at boot
   * @throws SourceException when the file cannot be read, a pointer is invalid, the rows pointer
   *     does not point to an array, the template is missing, a predicate or datatype in the mapping
   *     is not a valid absolute IRI, or reload is configured for a {@code classpath:} location or
   *     with a negative value
   */
  public JsonResourceRepository(
      URI url,
      String rowsPointer,
      String subjectTemplate,
      List<JsonPointerMapping> mappings,
      Integer reloadSeconds) {
    this(url, rowsPointer, subjectTemplate, mappings, reloadSeconds, JsonReaderSettings.resolve());
  }

  /**
   * Loads the JSON file and indexes its records by rendered subject IRI, optionally reloading the
   * file when it changes (feature 050), with explicit module-local reader settings (feature 066): a
   * file-based location larger than the settings' threshold is streamed instead of read into
   * memory.
   *
   * @param url the location of the JSON file (a file path or a {@code classpath:} location)
   * @param rowsPointer the JSONPointer to the array holding the records, e.g. {@code /items}
   * @param subjectTemplate the subject IRI template with {@code {pointer}} placeholders
   * @param mappings the pointer-to-predicate mappings
   * @param reloadSeconds the minimum number of seconds between modification checks; {@code 0}
   *     checks on every query; {@code null} reads the file once, at boot
   * @param settings the module-local reader settings; {@code null} resolves them
   * @throws SourceException when the file cannot be read, a pointer is invalid, the rows pointer
   *     does not point to an array, the template is missing, a predicate or datatype in the mapping
   *     is not a valid absolute IRI, reload is configured for a {@code classpath:} location or with
   *     a negative value, or the settings are invalid
   */
  public JsonResourceRepository(
      URI url,
      String rowsPointer,
      String subjectTemplate,
      List<JsonPointerMapping> mappings,
      Integer reloadSeconds,
      JsonReaderSettings settings) {
    this.mappings = mappings != null ? List.copyOf(mappings) : List.of();
    for (JsonPointerMapping mapping : this.mappings) {
      checkPointer(mapping.pointer(), "A pointer mapping");
    }
    checkMappingIris(this.mappings);
    if (reloadSeconds != null && reloadSeconds < 0) {
      throw new SourceException("The JSON data source has a negative reload-seconds.", null);
    }
    this.url = url;
    this.rowsPointer = rowsPointer;
    this.subjectTemplate = subjectTemplate;
    this.reloadSeconds = reloadSeconds;
    this.settings = JsonReaderSettings.orResolve(settings);
    // Feature 075 (ADR 0103): the decision and the file to read are resolved together — a
    // classpath: resource above the threshold is spooled to a temporary file and streamed from the
    // spool exactly like a file-based source; at or below the threshold the in-memory read applies
    // and no spool is left behind.
    JsonTable.Source source = JsonTable.resolveSource(url, this.settings);
    this.streaming = source.streaming();
    this.sourcePath = source.path();
    this.streamUrl = source.spooled() ? source.path().toUri() : url;
    // The load fails fast on a missing or unreadable file, before the reload check below.
    this.store = buildStore();
    this.reloadPath = reloadSeconds != null ? reloadPath(url) : null;
    this.lastModified = reloadPath != null ? stat(reloadPath) : null;
    this.lastCheckNanos = System.nanoTime();
  }

  /**
   * Whether this repository streams a large source (features 066 and 075) instead of holding it in
   * memory.
   */
  public boolean isStreaming() {
    return streaming;
  }

  /**
   * How the records of a subject are fetched: from the in-memory index, or by seeking to their
   * offsets in the file (the streaming strategy, feature 066).
   */
  private interface RecordStore {
    List<JsonNode> recordsFor(String subject);
  }

  /** Builds the boot index with the strategy chosen at construction; also runs on a reload. */
  private RecordStore buildStore() {
    if (streaming) {
      return buildStreamingStore();
    }
    // The in-memory read is explicit here: the strategy was decided at construction, and the read
    // must not re-decide it for a file that grew in between.
    return inMemoryStore(index(JsonTable.loadInMemory(url, rowsPointer), subjectTemplate));
  }

  private static RecordStore inMemoryStore(Map<String, List<JsonNode>> index) {
    return subject -> index.getOrDefault(subject, List.of());
  }

  /**
   * Streams the records once, rendering each record's subject IRI and keeping only its byte offset;
   * a query then seeks to the offsets of the matching records and parses only those. The stream
   * reads {@link #streamUrl} — the url itself, or the temporary spool of a {@code classpath:}
   * resource above the threshold (feature 075) — so the offsets always match the file the queries
   * seek in.
   */
  private RecordStore buildStreamingStore() {
    validateTemplate(subjectTemplate);
    Map<String, List<Long>> offsetsBySubject = new LinkedHashMap<>();
    JsonTable.streamRows(
        streamUrl,
        rowsPointer,
        (offset, record) ->
            offsetsBySubject
                .computeIfAbsent(render(subjectTemplate, record), key -> new ArrayList<>())
                .add(offset));
    return streamingStore(sourcePath, offsetsBySubject);
  }

  private RecordStore streamingStore(Path path, Map<String, List<Long>> offsetsBySubject) {
    return subject -> {
      List<Long> offsets = offsetsBySubject.get(subject);
      if (offsets == null || offsets.isEmpty()) {
        return List.of();
      }
      List<JsonNode> records = new ArrayList<>(offsets.size());
      for (long offset : offsets) {
        JsonNode record = JsonTable.readRow(path, offset);
        // The file may have changed since the index was built: never serve the wrong record's
        // triples silently — fail loudly so a reload or a restart picks up the change.
        if (!render(subjectTemplate, record).equals(subject)) {
          throw new SourceException(
              "The JSON data source changed since its index was built; set reload-seconds or"
                  + " restart to pick up the change.",
              null);
        }
        records.add(record);
      }
      return records;
    };
  }

  /** The file to seek in for the streaming strategy; used on the reload flip, always file-based. */
  private static Path sourcePath(URI url) {
    try {
      Path path = JsonTable.filePath(url);
      if (path == null) {
        throw new SourceException("The JSON data source has no file to stream from.", null);
      }
      return path;
    } catch (IOException e) {
      throw new SourceException("The JSON data source could not be read.", e);
    }
  }

  /**
   * Fails fast on a predicate or datatype IRI in the mapping configuration that is not a valid
   * absolute IRI (feature 050): a typo stops the boot instead of failing every request later.
   */
  private static void checkMappingIris(List<JsonPointerMapping> mappings) {
    for (JsonPointerMapping mapping : mappings) {
      checkIri(mapping.predicate(), "A JSON pointer mapping predicate");
      checkIri(mapping.datatype(), "A JSON pointer mapping datatype");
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
      Path path = JsonTable.filePath(url);
      if (path == null) {
        throw new SourceException(
            "Reload is not supported for a classpath: JSON data source; use a file path.", null);
      }
      return path;
    } catch (IOException e) {
      throw new SourceException("The JSON data source has an unsupported url scheme.", e);
    }
  }

  private static FileTime stat(Path path) {
    try {
      return Files.getLastModifiedTime(path);
    } catch (IOException e) {
      throw new SourceException("The JSON data source could not be inspected.", e);
    }
  }

  /** Validates the subject template: present, and every placeholder a valid JSONPointer. */
  private static void validateTemplate(String subjectTemplate) {
    if (subjectTemplate == null || subjectTemplate.isBlank()) {
      throw new SourceException("The JSON data source has no subject-template.", null);
    }
    Matcher placeholders = PLACEHOLDER.matcher(subjectTemplate);
    while (placeholders.find()) {
      checkPointer(placeholders.group(1), "The subject-template placeholder");
    }
  }

  private static Map<String, List<JsonNode>> index(JsonTable table, String subjectTemplate) {
    validateTemplate(subjectTemplate);
    Map<String, List<JsonNode>> index = new LinkedHashMap<>();
    for (JsonNode row : table.rows()) {
      index.computeIfAbsent(render(subjectTemplate, row), key -> new ArrayList<>()).add(row);
    }
    return index;
  }

  /** Refuses a pointer that is not valid JSONPointer syntax, so a typo fails the boot. */
  private static void checkPointer(String pointer, String what) {
    if (pointer == null) {
      throw new SourceException(what + " is missing.", null);
    }
    try {
      JsonPointer.compile(pointer);
    } catch (IllegalArgumentException e) {
      throw new SourceException(what + " '" + pointer + "' is not a valid JSONPointer.", e);
    }
  }

  /**
   * Replaces every {@code {pointer}} placeholder of the template by the record's value at that
   * pointer; a missing or null value renders as the empty string, like an absent CSV cell.
   */
  static String render(String subjectTemplate, JsonNode row) {
    Matcher matcher = PLACEHOLDER.matcher(subjectTemplate);
    StringBuilder subject = new StringBuilder();
    while (matcher.find()) {
      JsonNode value = row.at(matcher.group(1));
      if (value.isContainer()) {
        throw new SourceException(
            "The subject-template pointer {"
                + matcher.group(1)
                + "} holds an object or array, not a value.",
            null);
      }
      matcher.appendReplacement(subject, Matcher.quoteReplacement(text(value)));
    }
    matcher.appendTail(subject);
    return subject.toString();
  }

  /**
   * The current store: the boot store when reload is disabled, otherwise the boot store re-built
   * when the file's modification time changed since the last check (feature 050). A reload
   * re-evaluates the threshold while the source is in memory and can flip it to streaming (feature
   * 075, ADR 0103). A failed reload propagates as a {@link SourceException} and is retried on the
   * next check.
   */
  private RecordStore currentStore() {
    if (reloadSeconds == null) {
      return store;
    }
    long now = System.nanoTime();
    if (now - lastCheckNanos < reloadSeconds * 1_000_000_000L) {
      return store;
    }
    lastCheckNanos = now;
    FileTime modified = stat(reloadPath);
    if (modified.equals(lastModified)) {
      return store;
    }
    if (!streaming && JsonTable.useStreaming(url, settings)) {
      // Feature 075 (ADR 0103), converged with the CSV source (ADR 0093): a reload re-evaluates
      // the threshold while the source is in memory — a file grown beyond it flips the source to
      // streaming. A streaming source stays streaming until reboot; its offset index is rebuilt
      // below. Reload refuses a classpath: location, so the flip is always file-based.
      streaming = true;
      sourcePath = sourcePath(url);
    }
    RecordStore reloaded = buildStore();
    store = reloaded;
    lastModified = modified;
    return reloaded;
  }

  @Override
  public Optional<Graph> findByResource(
      UserContext userContext, SpResource spResource, Profile profile) {
    // Same resource IRI as the SPARQL endpoint adapter builds (feature 001).
    String uri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
    List<JsonNode> rows = currentStore().recordsFor(uri);
    if (rows.isEmpty()) {
      return Optional.empty();
    }
    Graph graph = rdf.createGraph();
    IRI subject = rdf.createIRI(uri);
    for (JsonNode row : rows) {
      for (JsonPointerMapping mapping : mappings) {
        if (mapping.predicate() == null) {
          continue;
        }
        String value = text(row.at(mapping.pointer()));
        if (mapping.iri()) {
          // Feature 050: the value is an absolute IRI as-is; a blank value yields no triple.
          if (value.isBlank()) {
            continue;
          }
          graph.add(subject, rdf.createIRI(mapping.predicate()), rdf.createIRI(value));
        } else {
          if (value.isEmpty()) {
            continue;
          }
          graph.add(subject, rdf.createIRI(mapping.predicate()), literal(value, mapping));
        }
      }
    }
    return graph.size() > 0 ? Optional.of(graph) : Optional.empty();
  }

  /**
   * The lexical form of a value node; the empty string for a missing node, a null node, an empty
   * text and a container node (an object or array yields no triple).
   */
  private static String text(JsonNode value) {
    if (value == null || value.isMissingNode() || value.isNull() || value.isContainer()) {
      return "";
    }
    return value.asText();
  }

  /** The node value as a literal: language-tagged, typed, or a plain string literal. */
  private Literal literal(String value, JsonPointerMapping mapping) {
    if (mapping.language() != null && !mapping.language().isBlank()) {
      return rdf.createLiteral(value, mapping.language());
    }
    if (mapping.datatype() != null && !mapping.datatype().isBlank()) {
      return rdf.createLiteral(value, rdf.createIRI(mapping.datatype()));
    }
    return rdf.createLiteral(value);
  }
}
