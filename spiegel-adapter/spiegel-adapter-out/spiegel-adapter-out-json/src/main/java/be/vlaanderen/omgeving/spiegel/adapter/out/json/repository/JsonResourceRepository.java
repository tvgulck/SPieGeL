package be.vlaanderen.omgeving.spiegel.adapter.out.json.repository;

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
 * pointer-to-predicate mapping (feature 045, FR-DS-02, phase 1; feature 050, phase 2).
 *
 * <p>The {@code rows-pointer} (e.g. {@code /items}) selects the array that holds the records. The
 * {@code subject-template} (e.g. {@code https://example.org/id/{/id}}) renders the subject IRI of
 * every record: each {@code {pointer}} placeholder is replaced by the record's value at that
 * JSONPointer. Every present, non-empty value node of a mapped pointer becomes a triple with the
 * configured predicate: a literal, optionally typed with a datatype or tagged with a language, or —
 * when the mapping's {@code iri} flag is set (feature 050) — an IRI resource whose IRI is the value
 * as-is. Records are indexed by their rendered subject IRI when the file is loaded into memory (see
 * {@link JsonTable}); a query looks the requested resource IRI up in that index, so an unknown id
 * answers {@link Optional#empty()} and the web layer turns it into the usual 404.
 *
 * <p>Phase 1 read the file once, at construction time. Feature 050 adds an opt-in {@code
 * reloadSeconds}: when set, a query first stats the file (at most once every {@code reloadSeconds}
 * seconds; {@code 0} stats on every query) and re-reads and re-indexes it when its modification
 * time changed, so edits appear without a restart. {@code null} keeps the read-once-at-boot
 * behaviour exactly. Reload requires a file-based location; a {@code classpath:} location with
 * reload configured fails fast at boot. A pointer that holds an object or an array yields no
 * triple, and several records that render the same subject merge their triples into one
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
  private final RDF rdf = new SimpleRDF();

  private volatile Map<String, List<JsonNode>> rowsBySubject;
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
   * file when it changes (feature 050).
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
    // The load fails fast on a missing or unreadable file, before the reload check below.
    this.rowsBySubject = index(JsonTable.load(url, rowsPointer), subjectTemplate);
    this.reloadPath = reloadSeconds != null ? reloadPath(url) : null;
    this.lastModified = reloadPath != null ? stat(reloadPath) : null;
    this.lastCheckNanos = System.nanoTime();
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

  private static Map<String, List<JsonNode>> index(JsonTable table, String subjectTemplate) {
    if (subjectTemplate == null || subjectTemplate.isBlank()) {
      throw new SourceException("The JSON data source has no subject-template.", null);
    }
    Matcher placeholders = PLACEHOLDER.matcher(subjectTemplate);
    while (placeholders.find()) {
      checkPointer(placeholders.group(1), "The subject-template placeholder");
    }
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
   * The current index: the boot index when reload is disabled, otherwise the boot index re-read
   * when the file's modification time changed since the last check (feature 050). A failed reload
   * propagates as a {@link SourceException} and is retried on the next check.
   */
  private Map<String, List<JsonNode>> currentIndex() {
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
    Map<String, List<JsonNode>> reloaded = index(JsonTable.load(url, rowsPointer), subjectTemplate);
    rowsBySubject = reloaded;
    lastModified = modified;
    return reloaded;
  }

  @Override
  public Optional<Graph> findByResource(
      UserContext userContext, SpResource spResource, Profile profile) {
    // Same resource IRI as the SPARQL endpoint adapter builds (feature 001).
    String uri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
    List<JsonNode> rows = currentIndex().get(uri);
    if (rows == null || rows.isEmpty()) {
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
