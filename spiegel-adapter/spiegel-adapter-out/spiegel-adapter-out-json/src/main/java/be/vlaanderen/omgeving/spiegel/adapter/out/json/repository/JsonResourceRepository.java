package be.vlaanderen.omgeving.spiegel.adapter.out.json.repository;

import be.vlaanderen.omgeving.spiegel.adapter.out.json.JsonTable;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.net.URI;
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
 * pointer-to-predicate mapping (feature 045, FR-DS-02, phase 1).
 *
 * <p>The {@code rows-pointer} (e.g. {@code /items}) selects the array that holds the records. The
 * {@code subject-template} (e.g. {@code https://example.org/id/{/id}}) renders the subject IRI of
 * every record: each {@code {pointer}} placeholder is replaced by the record's value at that
 * JSONPointer. Every present, non-empty value node of a mapped pointer becomes a literal triple
 * with the configured predicate, optionally typed with a datatype or tagged with a language.
 * Records are indexed by their rendered subject IRI when the file is loaded into memory (see {@link
 * JsonTable}); a query looks the requested resource IRI up in that index, so an unknown id answers
 * {@link Optional#empty()} and the web layer turns it into the usual 404.
 *
 * <p>Phase 1 keeps the mapping literal-only: a value node never becomes an IRI, a pointer that
 * holds an object or an array yields no triple, and several records that render the same subject
 * merge their triples into one description.
 */
public class JsonResourceRepository implements ResourceRepository {

  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^}]+)\\}");

  private final List<JsonPointerMapping> mappings;
  private final Map<String, List<JsonNode>> rowsBySubject;
  private final RDF rdf = new SimpleRDF();

  /**
   * Loads the JSON file and indexes its records by rendered subject IRI.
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
    this.mappings = mappings != null ? List.copyOf(mappings) : List.of();
    for (JsonPointerMapping mapping : this.mappings) {
      checkPointer(mapping.pointer(), "A pointer mapping");
    }
    this.rowsBySubject = index(JsonTable.load(url, rowsPointer), subjectTemplate);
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

  @Override
  public Optional<Graph> findByResource(
      UserContext userContext, SpResource spResource, Profile profile) {
    // Same resource IRI as the SPARQL endpoint adapter builds (feature 001).
    String uri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
    List<JsonNode> rows = rowsBySubject.get(uri);
    if (rows == null || rows.isEmpty()) {
      return Optional.empty();
    }
    Graph graph = rdf.createGraph();
    IRI subject = rdf.createIRI(uri);
    for (JsonNode row : rows) {
      for (JsonPointerMapping mapping : mappings) {
        String value = text(row.at(mapping.pointer()));
        if (value.isEmpty() || mapping.predicate() == null) {
          continue;
        }
        graph.add(subject, rdf.createIRI(mapping.predicate()), literal(value, mapping));
      }
    }
    return graph.size() > 0 ? Optional.of(graph) : Optional.empty();
  }

  /**
   * The lexical form of a value node; the empty string for a missing node, a null node, an empty
   * text and a container node (an object or array yields no triple in phase 1).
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
