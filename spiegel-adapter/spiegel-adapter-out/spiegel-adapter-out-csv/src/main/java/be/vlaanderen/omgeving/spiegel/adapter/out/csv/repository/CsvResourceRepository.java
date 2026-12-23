package be.vlaanderen.omgeving.spiegel.adapter.out.csv.repository;

import be.vlaanderen.omgeving.spiegel.adapter.out.csv.CsvTable;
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

/**
 * ResourceRepository that publishes a read-only CSV file as Linked Data through a declarative
 * column-to-predicate mapping (feature 043, FR-DS-02, phase 1).
 *
 * <p>The {@code subject-template} (e.g. {@code https://example.org/id/{col1}}) renders the subject
 * IRI of every row: each {@code {column}} placeholder is replaced by the row's cell value. Every
 * non-empty cell of a mapped column becomes a literal triple with the configured predicate,
 * optionally typed with a datatype or tagged with a language. Rows are indexed by their rendered
 * subject IRI when the file is loaded into memory (see {@link CsvTable}); a query looks the
 * requested resource IRI up in that index, so an unknown id answers {@link Optional#empty()} and
 * the web layer turns it into the usual 404.
 *
 * <p>Phase 1 keeps the mapping literal-only: a column value never becomes an IRI, and several rows
 * that render the same subject merge their triples into one description.
 */
public class CsvResourceRepository implements ResourceRepository {

  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^}]+)\\}");

  private final List<CsvColumnMapping> columns;
  private final Map<String, List<Map<String, String>>> rowsBySubject;
  private final RDF rdf = new SimpleRDF();

  /**
   * Loads the CSV file and indexes its rows by rendered subject IRI.
   *
   * @param url the location of the CSV file (a file path or a {@code classpath:} location)
   * @param subjectTemplate the subject IRI template with {@code {column}} placeholders
   * @param columns the column-to-predicate mappings
   * @throws SourceException when the file cannot be read, the template is missing, or the template
   *     refers to a column the file does not have
   */
  public CsvResourceRepository(URI url, String subjectTemplate, List<CsvColumnMapping> columns) {
    this.columns = columns != null ? List.copyOf(columns) : List.of();
    this.rowsBySubject = index(CsvTable.load(url), subjectTemplate);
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

  @Override
  public Optional<Graph> findByResource(
      UserContext userContext, SpResource spResource, Profile profile) {
    // Same resource IRI as the SPARQL endpoint adapter builds (feature 001).
    String uri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
    List<Map<String, String>> rows = rowsBySubject.get(uri);
    if (rows == null || rows.isEmpty()) {
      return Optional.empty();
    }
    Graph graph = rdf.createGraph();
    IRI subject = rdf.createIRI(uri);
    for (Map<String, String> row : rows) {
      for (CsvColumnMapping mapping : columns) {
        String value = row.get(mapping.column());
        if (value == null || value.isEmpty() || mapping.predicate() == null) {
          continue;
        }
        graph.add(subject, rdf.createIRI(mapping.predicate()), literal(value, mapping));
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
