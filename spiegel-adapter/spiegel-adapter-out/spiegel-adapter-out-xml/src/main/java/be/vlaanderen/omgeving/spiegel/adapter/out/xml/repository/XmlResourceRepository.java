package be.vlaanderen.omgeving.spiegel.adapter.out.xml.repository;

import be.vlaanderen.omgeving.spiegel.adapter.out.xml.XmlTable;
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
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpression;
import javax.xml.xpath.XPathExpressionException;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.Literal;
import org.apache.commons.rdf.api.RDF;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.w3c.dom.Attr;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * ResourceRepository that publishes a read-only XML file as Linked Data through a declarative
 * XPath-to-predicate mapping (feature 057, FR-DS-02, phase 1; feature 080, phase 2), mirroring the
 * JSON source (feature 045).
 *
 * <p>The {@code rows-xpath} (e.g. {@code /countries/country}) selects the elements that hold the
 * records. The {@code subject-template} (e.g. {@code https://example.org/id/{code}}) renders the
 * subject IRI of every record: each {@code {xpath}} placeholder is replaced by the record's value
 * at that XPath, evaluated relative to the record element. Every present, non-empty value of a
 * mapped XPath becomes a triple with the configured predicate: a literal, optionally typed with a
 * datatype or tagged with a language, or — when the mapping's {@code iri} flag is set (feature 080,
 * mirroring feature 050) — an IRI resource whose IRI is the value as-is. A value is the XPath
 * string-value of the first matching node — the text of a leaf element, the value of an attribute
 * ({@code @code}), the text of a nested path ({@code capital/name}); an XPath that matches nothing
 * yields the empty string and no triple. Records are indexed by their rendered subject IRI when the
 * file is loaded into memory; a query looks the requested resource IRI up in that index, so an
 * unknown id answers {@link Optional#empty()} and the web layer turns it into the usual 404.
 *
 * <p>The language tag of a literal comes from the mapping's {@code language} option; when the
 * mapping declares none, the document's own {@code xml:lang} applies (feature 080): the nearest
 * {@code xml:lang} of the value node or its ancestors tags the literal, an explicitly empty {@code
 * xml:lang=""} undeclares the language, and a mapping {@code datatype} wins over the document's
 * {@code xml:lang} because a typed literal cannot carry a language tag.
 *
 * <p>How the records are read depends on the file size (feature 080, mirroring the CSV source of
 * feature 065, ADR 0093). A file with at most {@link XmlTable#DEFAULT_MAX_IN_MEMORY_ROWS} record
 * elements is indexed by its rendered subject IRI when it is loaded into memory (see {@link
 * XmlTable}); a query looks the requested resource IRI up in that index. A larger file is never
 * held in memory: the boot pass still streams and validates it once (so a missing, unreadable or
 * unparseable file still fails fast), but retains no records, and every query streams the file
 * through {@link XmlTable#streamRows(URI, String, java.util.function.Consumer)}, converting only
 * the records that render the requested subject IRI. Both paths share one triple conversion, so a
 * streamed source answers exactly what an in-memory index would for the documented, record-relative
 * mapping form. Streaming requires a simple absolute rows XPath and mapping XPaths that stay inside
 * the record element; anything else fails fast at boot rather than answering silently differently.
 *
 * <p>Phase 1 read the file once, at construction time. The same opt-in {@code reloadSeconds} as the
 * JSON source (feature 050) is supported: when set, a query first stats the file (at most once
 * every {@code reloadSeconds} seconds; {@code 0} stats on every query) and re-reads and re-indexes
 * it when its modification time changed. {@code null} keeps the read-once-at-boot behaviour
 * exactly. Reload requires a file-based location; a {@code classpath:} location with reload
 * configured fails fast at boot. The reload machinery serves the in-memory index only: a streamed
 * source re-reads the file on every query anyway, so its content is always current and {@code
 * reloadSeconds} does not throttle it. Several records that render the same subject merge their
 * triples into one description.
 */
public class XmlResourceRepository implements ResourceRepository {

  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^}]+)\\}");

  /**
   * The XPath axes and steps that can reach outside the record element. A streamed record is read
   * alone, so a mapping XPath that uses one of these would silently match nothing where the
   * in-memory read could match; streaming mode refuses them at boot instead (feature 080).
   */
  private static final List<String> OUTSIDE_RECORD =
      List.of(
          "ancestor::",
          "parent::",
          "following::",
          "preceding::",
          "following-sibling::",
          "preceding-sibling::");

  /** A mapping with its XPath compiled once, at construction. */
  private record CompiledMapping(XmlXPathMapping mapping, XPathExpression expression) {}

  private final List<CompiledMapping> mappings;
  private final URI url;
  private final String rowsXpath;
  private final String subjectTemplate;
  private final List<XPathExpression> subjectExpressions;
  private final Integer reloadSeconds;
  private final int maxInMemoryRows;
  private final Path reloadPath;
  private final RDF rdf = new SimpleRDF();

  /**
   * The records by rendered subject IRI, or {@code null} when the file exceeded {@link
   * #maxInMemoryRows} and queries stream it (feature 080).
   */
  private volatile Map<String, List<Element>> rowsBySubject;

  private volatile FileTime lastModified;
  private volatile long lastCheckNanos;

  /**
   * Loads the XML file once and indexes its records by rendered subject IRI; no reload (phase 1
   * behaviour). A file above {@link XmlTable#DEFAULT_MAX_IN_MEMORY_ROWS} record elements is
   * streamed per query instead (feature 080).
   *
   * @param url the location of the XML file (a file path or a {@code classpath:} location)
   * @param rowsXpath the XPath selecting the record elements, e.g. {@code /countries/country}
   * @param subjectTemplate the subject IRI template with {@code {xpath}} placeholders
   * @param mappings the XPath-to-predicate mappings
   * @throws SourceException when the file cannot be read, an XPath is invalid, the rows XPath
   *     selects no record elements, or the template is missing
   */
  public XmlResourceRepository(
      URI url, String rowsXpath, String subjectTemplate, List<XmlXPathMapping> mappings) {
    this(url, rowsXpath, subjectTemplate, mappings, null);
  }

  /**
   * Loads the XML file and indexes its records by rendered subject IRI, optionally reloading the
   * file when it changes. A file above {@link XmlTable#DEFAULT_MAX_IN_MEMORY_ROWS} record elements
   * is streamed per query instead (feature 080).
   *
   * @param url the location of the XML file (a file path or a {@code classpath:} location)
   * @param rowsXpath the XPath selecting the record elements, e.g. {@code /countries/country}
   * @param subjectTemplate the subject IRI template with {@code {xpath}} placeholders
   * @param mappings the XPath-to-predicate mappings
   * @param reloadSeconds the minimum number of seconds between modification checks; {@code 0}
   *     checks on every query; {@code null} reads the file once, at boot
   * @throws SourceException when the file cannot be read, an XPath is invalid, the rows XPath
   *     selects no record elements, the template is missing, a predicate or datatype in the mapping
   *     is not a valid absolute IRI, or reload is configured for a {@code classpath:} location or
   *     with a negative value
   */
  public XmlResourceRepository(
      URI url,
      String rowsXpath,
      String subjectTemplate,
      List<XmlXPathMapping> mappings,
      Integer reloadSeconds) {
    this(
        url,
        rowsXpath,
        subjectTemplate,
        mappings,
        reloadSeconds,
        XmlTable.DEFAULT_MAX_IN_MEMORY_ROWS);
  }

  /**
   * Loads the XML file with an explicit in-memory threshold (feature 080): at most {@code
   * maxInMemoryRows} record elements are indexed in memory; a larger file is streamed per query.
   *
   * @param url the location of the XML file (a file path or a {@code classpath:} location)
   * @param rowsXpath the XPath selecting the record elements, e.g. {@code /countries/country}
   * @param subjectTemplate the subject IRI template with {@code {xpath}} placeholders
   * @param mappings the XPath-to-predicate mappings
   * @param reloadSeconds the minimum number of seconds between modification checks; {@code 0}
   *     checks on every query; {@code null} reads the file once, at boot
   * @param maxInMemoryRows the maximum number of record elements held in memory; {@code 0} always
   *     streams
   * @throws SourceException when the file cannot be read, an XPath is invalid, the rows XPath
   *     selects no record elements, the template is missing, a predicate or datatype in the mapping
   *     is not a valid absolute IRI, reload is configured for a {@code classpath:} location or with
   *     a negative value, {@code maxInMemoryRows} is negative, or a streamed source maps an XPath
   *     that reaches outside the record element
   */
  public XmlResourceRepository(
      URI url,
      String rowsXpath,
      String subjectTemplate,
      List<XmlXPathMapping> mappings,
      Integer reloadSeconds,
      int maxInMemoryRows) {
    List<XmlXPathMapping> configured = mappings != null ? List.copyOf(mappings) : List.of();
    List<CompiledMapping> compiled = new ArrayList<>();
    for (XmlXPathMapping mapping : configured) {
      checkXpath(mapping.xpath(), "An XPath mapping");
      compiled.add(new CompiledMapping(mapping, XmlTable.compile(mapping.xpath())));
    }
    this.mappings = List.copyOf(compiled);
    checkMappingIris(configured);
    if (reloadSeconds != null && reloadSeconds < 0) {
      throw new SourceException("The XML data source has a negative reload-seconds.", null);
    }
    if (maxInMemoryRows < 0) {
      throw new SourceException("The XML data source has a negative max-in-memory-rows.", null);
    }
    this.url = url;
    this.rowsXpath = rowsXpath;
    this.subjectTemplate = subjectTemplate;
    this.reloadSeconds = reloadSeconds;
    this.maxInMemoryRows = maxInMemoryRows;
    // The load fails fast on a missing or unreadable file, before the template check below.
    XmlTable table = XmlTable.load(url, rowsXpath, maxInMemoryRows);
    // The subject template is validated in both read modes, so a typo stops the boot even when
    // the file is streamed (feature 080).
    this.subjectExpressions = compileSubjectTemplate(subjectTemplate);
    if (table.materialised()) {
      this.rowsBySubject = index(table, subjectTemplate, subjectExpressions);
    } else {
      // A streamed record is read alone: a mapping XPath that reaches outside the record would
      // silently match nothing, so it fails the boot instead (feature 080).
      checkRecordLocal();
      this.rowsBySubject = null;
    }
    this.reloadPath = reloadSeconds != null ? reloadPath(url) : null;
    this.lastModified = reloadPath != null ? stat(reloadPath) : null;
    this.lastCheckNanos = System.nanoTime();
  }

  /**
   * Fails fast on a predicate or datatype IRI in the mapping configuration that is not a valid
   * absolute IRI: a typo stops the boot instead of failing every request later.
   */
  private static void checkMappingIris(List<XmlXPathMapping> mappings) {
    for (XmlXPathMapping mapping : mappings) {
      checkIri(mapping.predicate(), "An XML XPath mapping predicate");
      checkIri(mapping.datatype(), "An XML XPath mapping datatype");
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

  /** The file to stat for the reload check; refuses a {@code classpath:} location. */
  private static Path reloadPath(URI url) {
    try {
      Path path = XmlTable.filePath(url);
      if (path == null) {
        throw new SourceException(
            "Reload is not supported for a classpath: XML data source; use a file path.", null);
      }
      return path;
    } catch (IOException e) {
      throw new SourceException("The XML data source has an unsupported url scheme.", e);
    }
  }

  private static FileTime stat(Path path) {
    try {
      return Files.getLastModifiedTime(path);
    } catch (IOException e) {
      throw new SourceException("The XML data source could not be inspected.", e);
    }
  }

  /**
   * Compiles the {@code {xpath}} placeholders of the subject template once, at construction; a
   * missing template or a placeholder with invalid XPath syntax fails the boot in both read modes.
   */
  private static List<XPathExpression> compileSubjectTemplate(String subjectTemplate) {
    if (subjectTemplate == null || subjectTemplate.isBlank()) {
      throw new SourceException("The XML data source has no subject-template.", null);
    }
    Matcher placeholders = PLACEHOLDER.matcher(subjectTemplate);
    List<XPathExpression> expressions = new ArrayList<>();
    while (placeholders.find()) {
      String xpath = placeholders.group(1);
      checkXpath(xpath, "The subject-template placeholder");
      expressions.add(XmlTable.compile(xpath));
    }
    return List.copyOf(expressions);
  }

  private static Map<String, List<Element>> index(
      XmlTable table, String subjectTemplate, List<XPathExpression> expressions) {
    Map<String, List<Element>> index = new LinkedHashMap<>();
    for (Element row : table.rows()) {
      index
          .computeIfAbsent(render(subjectTemplate, row, expressions), key -> new ArrayList<>())
          .add(row);
    }
    return index;
  }

  /**
   * Refuses a missing XPath, so a typo fails the boot; the syntax check is in {@link
   * XmlTable#compile(String)}.
   */
  private static void checkXpath(String xpath, String what) {
    if (xpath == null) {
      throw new SourceException(what + " is missing.", null);
    }
  }

  /**
   * Fails fast on a mapping XPath or subject-template placeholder that can reach outside the record
   * element (feature 080): a streamed record is read alone, so such an XPath would silently match
   * nothing where the in-memory read could match. The check is conservative — it refuses every
   * XPath that starts with {@code /} or {@code ..}, contains a parent step, or uses an axis that
   * leaves the record — and applies to streaming mode only, so every existing in-memory
   * configuration keeps working unchanged.
   */
  private void checkRecordLocal() {
    for (CompiledMapping compiled : mappings) {
      checkRecordLocal(compiled.mapping().xpath(), "An XPath mapping");
    }
    Matcher placeholders = PLACEHOLDER.matcher(subjectTemplate);
    while (placeholders.find()) {
      checkRecordLocal(placeholders.group(1), "The subject-template placeholder");
    }
  }

  private static void checkRecordLocal(String xpath, String what) {
    String trimmed = xpath.trim();
    boolean outside =
        trimmed.startsWith("/")
            || trimmed.startsWith("..")
            || trimmed.contains("/..")
            || OUTSIDE_RECORD.stream().anyMatch(trimmed::contains);
    if (outside) {
      throw new SourceException(
          what
              + " '"
              + xpath
              + "' reaches outside the record element, which a streamed XML data source cannot"
              + " evaluate; use an XPath relative to the record element, e.g. name or capital/name.",
          null);
    }
  }

  /**
   * Replaces every {@code {xpath}} placeholder of the template by the record's value at that XPath;
   * a missing value renders as the empty string, like an absent CSV cell. The placeholder
   * expressions are compiled once and passed in, in placeholder order.
   */
  private static String render(
      String subjectTemplate, Element row, List<XPathExpression> expressions) {
    Matcher matcher = PLACEHOLDER.matcher(subjectTemplate);
    StringBuilder subject = new StringBuilder();
    int position = 0;
    while (matcher.find()) {
      String value = evaluate(expressions.get(position++), row);
      matcher.appendReplacement(subject, Matcher.quoteReplacement(value));
    }
    matcher.appendTail(subject);
    return subject.toString();
  }

  /** The string-value of the first node the expression matches, relative to the record element. */
  private static String evaluate(XPathExpression expression, Element row) {
    try {
      return (String) expression.evaluate(row, XPathConstants.STRING);
    } catch (XPathExpressionException e) {
      throw new SourceException("An XPath of the XML data source could not be evaluated.", e);
    }
  }

  /**
   * The current index: the boot index when reload is disabled, otherwise the boot index re-read
   * when the file's modification time changed since the last check; {@code null} when the file is
   * streamed per query (feature 080), in which case the reload machinery does not apply — a
   * streamed query reads the current file anyway. A failed reload propagates as a {@link
   * SourceException} and is retried on the next check.
   */
  private Map<String, List<Element>> currentIndex() {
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
    XmlTable table = XmlTable.load(url, rowsXpath, maxInMemoryRows);
    // A reloaded file can grow beyond the threshold: the source flips to streaming (null index).
    Map<String, List<Element>> reloaded = null;
    if (table.materialised()) {
      reloaded = index(table, subjectTemplate, subjectExpressions);
    } else {
      checkRecordLocal();
    }
    rowsBySubject = reloaded;
    lastModified = modified;
    return reloaded;
  }

  @Override
  public Optional<Graph> findByResource(
      UserContext userContext, SpResource spResource, Profile profile) {
    // Same resource IRI as the SPARQL endpoint adapter builds (feature 001).
    String uri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
    Map<String, List<Element>> index = currentIndex();
    if (index == null) {
      // Feature 080: no in-memory index — stream the file for this query.
      return streamFind(uri);
    }
    List<Element> rows = index.get(uri);
    if (rows == null || rows.isEmpty()) {
      return Optional.empty();
    }
    Graph graph = rdf.createGraph();
    IRI subject = rdf.createIRI(uri);
    for (Element row : rows) {
      addTriples(graph, subject, row);
    }
    return graph.size() > 0 ? Optional.of(graph) : Optional.empty();
  }

  /**
   * Answers a query by streaming the whole file and converting only the records that render the
   * requested subject IRI (feature 080) — the same conversion as the indexed path, so a streamed
   * source answers exactly what an in-memory index would, while memory stays bounded by the
   * matching records instead of the file size. A read or parse failure propagates as a {@link
   * SourceException}.
   */
  private Optional<Graph> streamFind(String uri) {
    Graph graph = rdf.createGraph();
    IRI subject = rdf.createIRI(uri);
    XmlTable.streamRows(
        url,
        rowsXpath,
        row -> {
          if (render(subjectTemplate, row, subjectExpressions).equals(uri)) {
            addTriples(graph, subject, row);
          }
        });
    return graph.size() > 0 ? Optional.of(graph) : Optional.empty();
  }

  /**
   * Converts every present, non-empty mapped value of one record into a triple; shared by both read
   * paths.
   */
  private void addTriples(Graph graph, IRI subject, Element row) {
    for (CompiledMapping compiled : mappings) {
      XmlXPathMapping mapping = compiled.mapping();
      if (mapping.predicate() == null) {
        continue;
      }
      String value = evaluate(compiled.expression(), row);
      if (mapping.iri()) {
        // Feature 080: the value is an absolute IRI as-is; a blank value yields no triple.
        if (value.isBlank()) {
          continue;
        }
        graph.add(subject, rdf.createIRI(mapping.predicate()), rdf.createIRI(value));
      } else {
        if (value.isEmpty()) {
          continue;
        }
        graph.add(
            subject,
            rdf.createIRI(mapping.predicate()),
            literal(value, mapping, compiled.expression(), row));
      }
    }
  }

  /**
   * The node value as a literal: the mapping's language tag wins, then its datatype, then — when
   * the mapping declares neither — the document's own {@code xml:lang} (feature 080), and finally a
   * plain string literal. An IRI mapping never reaches this method.
   */
  private Literal literal(
      String value, XmlXPathMapping mapping, XPathExpression expression, Element row) {
    if (mapping.language() != null && !mapping.language().isBlank()) {
      return rdf.createLiteral(value, mapping.language());
    }
    if (mapping.datatype() != null && !mapping.datatype().isBlank()) {
      return rdf.createLiteral(value, rdf.createIRI(mapping.datatype()));
    }
    String language = documentLanguage(expression, row);
    if (language != null) {
      return rdf.createLiteral(value, language);
    }
    return rdf.createLiteral(value);
  }

  /**
   * The document's own language tag for the value the expression matches (feature 080): the nearest
   * {@code xml:lang} of the first matching node or its ancestors, walking up from the node — for an
   * attribute value, from the element that carries the attribute. An explicitly empty {@code
   * xml:lang=""} undeclares the language and stops the walk; no {@code xml:lang} anywhere yields
   * {@code null}, and the literal stays plain exactly as in phase 1.
   */
  private static String documentLanguage(XPathExpression expression, Element row) {
    NodeList nodes;
    try {
      nodes = (NodeList) expression.evaluate(row, XPathConstants.NODESET);
    } catch (XPathExpressionException e) {
      throw new SourceException("An XPath of the XML data source could not be evaluated.", e);
    }
    if (nodes.getLength() == 0) {
      return null;
    }
    Node node = nodes.item(0);
    Node current = node instanceof Attr attr ? attr.getOwnerElement() : node;
    while (current != null) {
      if (current instanceof Element element && element.hasAttribute("xml:lang")) {
        String language = element.getAttribute("xml:lang");
        return language.isBlank() ? null : language;
      }
      current = current.getParentNode();
    }
    return null;
  }

  /**
   * Whether queries stream the file instead of serving an in-memory index (feature 080, ADR 0108):
   * {@code true} when the file exceeded the in-memory record threshold. Public so the bootstrap's
   * wiring tests and operational tooling can observe the mode, mirroring {@code
   * CsvResourceRepository.isStreaming()}.
   */
  public boolean isStreaming() {
    return rowsBySubject == null;
  }
}
