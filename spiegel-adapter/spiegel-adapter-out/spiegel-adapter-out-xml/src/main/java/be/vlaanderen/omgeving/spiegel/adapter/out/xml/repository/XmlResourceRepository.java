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
import org.w3c.dom.Element;

/**
 * ResourceRepository that publishes a read-only XML file as Linked Data through a declarative
 * XPath-to-predicate mapping (feature 057, FR-DS-02, phase 1), mirroring the JSON source (feature
 * 045).
 *
 * <p>The {@code rows-xpath} (e.g. {@code /countries/country}) selects the elements that hold the
 * records. The {@code subject-template} (e.g. {@code https://example.org/id/{code}}) renders the
 * subject IRI of every record: each {@code {xpath}} placeholder is replaced by the record's value
 * at that XPath, evaluated relative to the record element. Every present, non-empty value of a
 * mapped XPath becomes a triple with the configured predicate: a literal, optionally typed with a
 * datatype or tagged with a language. A value is the XPath string-value of the first matching node
 * — the text of a leaf element, the value of an attribute ({@code @code}), the text of a nested
 * path ({@code capital/name}); an XPath that matches nothing yields the empty string and no triple.
 * Records are indexed by their rendered subject IRI when the file is loaded into memory; a query
 * looks the requested resource IRI up in that index, so an unknown id answers {@link
 * Optional#empty()} and the web layer turns it into the usual 404.
 *
 * <p>The file is read once, at construction time, with the JDK-builtin parser hardened against DTDs
 * and external entities (see {@link XmlTable}). The same opt-in {@code reloadSeconds} as the JSON
 * source (feature 050) is supported: when set, a query first stats the file (at most once every
 * {@code reloadSeconds} seconds; {@code 0} stats on every query) and re-reads and re-indexes it
 * when its modification time changed. {@code null} keeps the read-once-at-boot behaviour exactly.
 * Reload requires a file-based location; a {@code classpath:} location with reload configured fails
 * fast at boot. Several records that render the same subject merge their triples into one
 * description.
 */
public class XmlResourceRepository implements ResourceRepository {

  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^}]+)\\}");

  /** A mapping with its XPath compiled once, at construction. */
  private record CompiledMapping(XmlXPathMapping mapping, XPathExpression expression) {}

  private final List<CompiledMapping> mappings;
  private final URI url;
  private final String rowsXpath;
  private final String subjectTemplate;
  private final Integer reloadSeconds;
  private final Path reloadPath;
  private final RDF rdf = new SimpleRDF();

  private volatile Map<String, List<Element>> rowsBySubject;
  private volatile FileTime lastModified;
  private volatile long lastCheckNanos;

  /**
   * Loads the XML file once and indexes its records by rendered subject IRI; no reload (phase 1
   * behaviour).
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
   * file when it changes.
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
    this.url = url;
    this.rowsXpath = rowsXpath;
    this.subjectTemplate = subjectTemplate;
    this.reloadSeconds = reloadSeconds;
    // The load fails fast on a missing or unreadable file, before the reload check below.
    this.rowsBySubject = index(XmlTable.load(url, rowsXpath), subjectTemplate);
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

  private static Map<String, List<Element>> index(XmlTable table, String subjectTemplate) {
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
   * Replaces every {@code {xpath}} placeholder of the template by the record's value at that XPath;
   * a missing value renders as the empty string, like an absent CSV cell. The placeholder
   * expressions are compiled once per index and passed in, in placeholder order.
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
   * when the file's modification time changed since the last check. A failed reload propagates as a
   * {@link SourceException} and is retried on the next check.
   */
  private Map<String, List<Element>> currentIndex() {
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
    Map<String, List<Element>> reloaded = index(XmlTable.load(url, rowsXpath), subjectTemplate);
    rowsBySubject = reloaded;
    lastModified = modified;
    return reloaded;
  }

  @Override
  public Optional<Graph> findByResource(
      UserContext userContext, SpResource spResource, Profile profile) {
    // Same resource IRI as the SPARQL endpoint adapter builds (feature 001).
    String uri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
    List<Element> rows = currentIndex().get(uri);
    if (rows == null || rows.isEmpty()) {
      return Optional.empty();
    }
    Graph graph = rdf.createGraph();
    IRI subject = rdf.createIRI(uri);
    for (Element row : rows) {
      for (CompiledMapping compiled : mappings) {
        XmlXPathMapping mapping = compiled.mapping();
        if (mapping.predicate() == null) {
          continue;
        }
        String value = evaluate(compiled.expression(), row);
        if (value.isEmpty()) {
          continue;
        }
        graph.add(subject, rdf.createIRI(mapping.predicate()), literal(value, mapping));
      }
    }
    return graph.size() > 0 ? Optional.of(graph) : Optional.empty();
  }

  /** The node value as a literal: language-tagged, typed, or a plain string literal. */
  private Literal literal(String value, XmlXPathMapping mapping) {
    if (mapping.language() != null && !mapping.language().isBlank()) {
      return rdf.createLiteral(value, mapping.language());
    }
    if (mapping.datatype() != null && !mapping.datatype().isBlank()) {
      return rdf.createLiteral(value, rdf.createIRI(mapping.datatype()));
    }
    return rdf.createLiteral(value);
  }
}
