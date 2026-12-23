package be.vlaanderen.omgeving.spiegel.adapter.out.xml;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpression;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * The records of an XML data source, loaded into memory up to a threshold (feature 057, FR-DS-02,
 * phase 1; feature 080, phase 2).
 *
 * <p>Phase 1 deliberately read the whole file into memory once, at construction time: the files
 * behind a declarative mapping are small, read-only extracts, and an in-memory table keeps the
 * repository simple and fast. Feature 080 keeps that fast path for small files but bounds it,
 * mirroring the CSV source (feature 065, ADR 0093): {@link #load(URI, String)} still parses the
 * whole file at boot — so a missing, unreadable or unparseable file still fails fast as a {@link
 * SourceException} — yet retains at most {@link #DEFAULT_MAX_IN_MEMORY_ROWS} record elements. A
 * file with more records yields a table that is {@linkplain #materialised() not materialised}:
 * {@link #rows()} refuses, and the repository answers queries by streaming the file through {@link
 * #streamRows(URI, String, Consumer)} instead, so a large XML dump no longer has to fit in memory.
 *
 * <p>The threshold counts record elements — the direct measure of what the index retains — and
 * works uniformly for {@code classpath:} and file locations, which a byte-size check cannot do for
 * classpath resources. Counting runs a streaming (StAX) pass over the whole file, which also
 * validates it; a file at or below the threshold is then parsed once more into memory, exactly as
 * phase 1 did, so the in-memory rows are byte-for-byte the rows phase 1 selected.
 *
 * <p>Streaming matches the rows XPath when it is a <strong>simple absolute path</strong> of element
 * names (e.g. {@code /countries/country}) — the documented form. A rows XPath with predicates, axes
 * or other XPath machinery keeps the phase-1 in-memory read at any size; extending the streamable
 * subset is a named later phase, not a silent gap.
 *
 * <p>Both parsers are hardened against DTDs and external entities (no XXE): the DOM parser through
 * secure processing (see {@link #newDocumentBuilder()}), the streaming parser through {@link
 * #newXmlStreamReader(InputStream)} — a {@code DOCTYPE} is refused outright by both.
 */
public final class XmlTable {

  /**
   * The default maximum number of record elements {@link #load(URI, String)} holds in memory; a
   * file with more records is read streaming (feature 080). Module-local setting with a documented
   * default, mirroring {@code CsvTable.DEFAULT_MAX_IN_MEMORY_ROWS}: every existing configuration
   * gets this default; {@link #load(URI, String, int)} and the repository's extra constructor
   * overload accept an explicit value.
   */
  public static final int DEFAULT_MAX_IN_MEMORY_ROWS = 50_000;

  /**
   * A simple absolute rows path: slash-separated element names only, e.g. {@code
   * /countries/country}. Anything else (predicates, axes, {@code //}, functions) is not streamable
   * and keeps the in-memory read.
   */
  private static final Pattern SIMPLE_PATH =
      Pattern.compile(
          "/[A-Za-z_][A-Za-z0-9_.-]*(?::[A-Za-z_][A-Za-z0-9_.-]*)?"
              + "(?:/[A-Za-z_][A-Za-z0-9_.-]*(?::[A-Za-z_][A-Za-z0-9_.-]*)?)*");

  private final List<Element> rows;
  private final boolean materialised;

  private XmlTable(List<Element> rows, boolean materialised) {
    this.rows = List.copyOf(rows);
    this.materialised = materialised;
  }

  /**
   * Loads the XML file at the given location with the {@link #DEFAULT_MAX_IN_MEMORY_ROWS default
   * threshold}.
   *
   * @param url the location of the XML file
   * @param rowsXpath the XPath selecting the record elements
   * @return the parsed table; {@link #materialised()} tells whether {@link #rows()} holds every
   *     record element
   * @throws SourceException when the file is missing, unreadable or unparseable, when the rows
   *     XPath is missing, invalid or selects no record elements
   */
  public static XmlTable load(URI url, String rowsXpath) {
    return load(url, rowsXpath, DEFAULT_MAX_IN_MEMORY_ROWS);
  }

  /**
   * Loads the XML file at the given location. A {@code classpath:} URL is resolved against the
   * class loader, a {@code file:} URL or a plain path against the file system; any other scheme is
   * refused. The {@code rowsXpath} is an XPath expression that selects the record elements (e.g.
   * {@code /countries/country}).
   *
   * <p>When the rows XPath is a simple absolute path, a streaming pass first counts the record
   * elements and validates the whole file: a file with more than {@code maxInMemoryRows} records is
   * not retained — the returned table is {@linkplain #materialised() not materialised}, its {@link
   * #rows()} refuses, and the caller is expected to stream the file through {@link #streamRows(URI,
   * String, Consumer)} instead. A file at or below the threshold is parsed into memory exactly as
   * phase 1 did. A rows XPath that is not a simple absolute path keeps the phase-1 in-memory read
   * at any size.
   *
   * @param url the location of the XML file
   * @param rowsXpath the XPath selecting the record elements
   * @param maxInMemoryRows the maximum number of record elements to hold in memory; {@code 0}
   *     always streams
   * @return the parsed table: one element per record when materialised
   * @throws SourceException when the file is missing, unreadable or unparseable, when the rows
   *     XPath is missing, invalid or selects no record elements, or {@code maxInMemoryRows} is
   *     negative
   */
  public static XmlTable load(URI url, String rowsXpath, int maxInMemoryRows) {
    if (url == null) {
      throw new SourceException("The XML data source has no url.", null);
    }
    if (maxInMemoryRows < 0) {
      throw new SourceException("The XML data source has a negative max-in-memory-rows.", null);
    }
    if (rowsXpath == null || rowsXpath.isBlank()) {
      throw new SourceException("The XML data source has no rows-xpath.", null);
    }
    List<String> path = simplePath(rowsXpath);
    if (path != null) {
      // The streaming pass validates the whole file and counts the records, retaining nothing.
      int count = countRows(url, path);
      if (count == 0) {
        throw new SourceException(
            "The rows XPath '" + rowsXpath + "' selects no record elements.", null);
      }
      if (count > maxInMemoryRows) {
        return new XmlTable(List.of(), false);
      }
    }
    // The in-memory read of phase 1: the whole document is parsed and the rows XPath evaluated,
    // so a small file yields byte-for-byte the rows phase 1 selected.
    Document document;
    try (InputStream in = open(url)) {
      document = newDocumentBuilder().parse(in);
    } catch (IOException | SAXException e) {
      throw new SourceException("The XML data source could not be read.", e);
    }
    return new XmlTable(selectRows(document, rowsXpath), true);
  }

  /**
   * Streams the record elements of the XML file at the given location, in document order, handing
   * each record to the consumer as an element of its own — nothing is retained beyond the current
   * record, so a large file never has to fit in memory (feature 080). The rows XPath must be a
   * simple absolute path (see {@link #load(URI, String, int)}); the record elements are matched by
   * their element names as written, mirroring the non-namespace-aware phase-1 parser.
   *
   * <p>Each record is handed over as a small in-memory element built from the streaming events, so
   * the caller evaluates its mapping XPaths exactly as on the in-memory rows. An {@code xml:lang}
   * in scope on an ancestor of the record is carried onto the record element, so the document's
   * language tags read the same in both read modes. The whole file is validated like the in-memory
   * reader validates it: a missing or unreadable file, a parse failure anywhere and a {@code
   * DOCTYPE} all fail as a {@link SourceException}.
   *
   * @param url the location of the XML file
   * @param rowsXpath the simple absolute XPath selecting the record elements
   * @param consumer the consumer that receives every record element, in document order
   * @throws SourceException when the file is missing, unreadable or unparseable, when the rows
   *     XPath is not a simple absolute path, or when the file carries a {@code DOCTYPE}
   */
  public static void streamRows(URI url, String rowsXpath, Consumer<Element> consumer) {
    if (url == null) {
      throw new SourceException("The XML data source has no url.", null);
    }
    List<String> path = simplePath(rowsXpath);
    if (path == null) {
      throw new SourceException(
          "A streamed XML data source requires a simple absolute rows-xpath of element names,"
              + " e.g. /countries/country: '"
              + rowsXpath
              + "'.",
          null);
    }
    try (InputStream in = open(url)) {
      XMLStreamReader reader = newXmlStreamReader(in);
      Document document = newDocumentBuilder().newDocument();
      List<String> elements = new ArrayList<>();
      List<String> languages = new ArrayList<>();
      while (reader.hasNext()) {
        int event = reader.next();
        if (event == XMLStreamConstants.START_ELEMENT) {
          String parentLanguage = languages.isEmpty() ? null : languages.get(languages.size() - 1);
          elements.add(qualifiedName(reader.getName()));
          String own = attribute(reader, "xml:lang");
          languages.add(own != null ? own : parentLanguage);
          if (elements.equals(path)) {
            // The reader is consumed up to and including the record's end element; the record's
            // own stack entries are popped here, because the loop never sees that end event.
            Element record = readRecord(reader, document, parentLanguage);
            consumer.accept(record);
            elements.remove(elements.size() - 1);
            languages.remove(languages.size() - 1);
          }
        } else if (event == XMLStreamConstants.END_ELEMENT) {
          elements.remove(elements.size() - 1);
          languages.remove(languages.size() - 1);
        } else if (event == XMLStreamConstants.DTD) {
          throw new SourceException(
              "The XML data source carries a DOCTYPE, which is refused.", null);
        }
      }
    } catch (XMLStreamException | IOException e) {
      throw new SourceException("The XML data source could not be read.", e);
    }
  }

  /**
   * Counts the record elements the simple absolute path selects, streaming the whole file and
   * retaining nothing; the pass validates the file, so a parse failure or a {@code DOCTYPE} fails
   * fast as a {@link SourceException}.
   */
  private static int countRows(URI url, List<String> path) {
    try (InputStream in = open(url)) {
      XMLStreamReader reader = newXmlStreamReader(in);
      List<String> elements = new ArrayList<>();
      int count = 0;
      while (reader.hasNext()) {
        int event = reader.next();
        if (event == XMLStreamConstants.START_ELEMENT) {
          elements.add(qualifiedName(reader.getName()));
          if (elements.equals(path)) {
            count++;
          }
        } else if (event == XMLStreamConstants.END_ELEMENT) {
          elements.remove(elements.size() - 1);
        } else if (event == XMLStreamConstants.DTD) {
          throw new SourceException(
              "The XML data source carries a DOCTYPE, which is refused.", null);
        }
      }
      return count;
    } catch (XMLStreamException | IOException e) {
      throw new SourceException("The XML data source could not be read.", e);
    }
  }

  /**
   * Reads one record element from the streaming reader into a small in-memory element of its own.
   * The reader must be positioned on the record's start element and is left on its end element. An
   * {@code xml:lang} in scope on the record's ancestors — but not on the record element itself,
   * which keeps its own — is carried onto the record element, so language tags read the same as in
   * the in-memory read, where the walk up from a value node reaches the real ancestors.
   */
  private static Element readRecord(
      XMLStreamReader reader, Document document, String inheritedLanguage)
      throws XMLStreamException {
    Element record = document.createElement(qualifiedName(reader.getName()));
    copyAttributes(reader, record);
    if (inheritedLanguage != null && !record.hasAttribute("xml:lang")) {
      record.setAttribute("xml:lang", inheritedLanguage);
    }
    Deque<Element> open = new ArrayDeque<>();
    open.push(record);
    int depth = 1;
    while (depth > 0) {
      int event = reader.next();
      if (event == XMLStreamConstants.START_ELEMENT) {
        Element child = document.createElement(qualifiedName(reader.getName()));
        copyAttributes(reader, child);
        open.peek().appendChild(child);
        open.push(child);
        depth++;
      } else if (event == XMLStreamConstants.END_ELEMENT) {
        open.pop();
        depth--;
      } else if (event == XMLStreamConstants.CHARACTERS
          || event == XMLStreamConstants.CDATA
          || event == XMLStreamConstants.SPACE) {
        open.peek().appendChild(document.createTextNode(reader.getText()));
      } else if (event == XMLStreamConstants.DTD) {
        throw new SourceException("The XML data source carries a DOCTYPE, which is refused.", null);
      }
    }
    return record;
  }

  /** Copies the attributes of the current start element, named as written (prefix included). */
  private static void copyAttributes(XMLStreamReader reader, Element element) {
    for (int i = 0; i < reader.getAttributeCount(); i++) {
      element.setAttribute(qualifiedName(reader.getAttributeName(i)), reader.getAttributeValue(i));
    }
  }

  /** The value of the named attribute of the current start element, or {@code null} when absent. */
  private static String attribute(XMLStreamReader reader, String name) {
    for (int i = 0; i < reader.getAttributeCount(); i++) {
      if (qualifiedName(reader.getAttributeName(i)).equals(name)) {
        return reader.getAttributeValue(i);
      }
    }
    return null;
  }

  /**
   * The element or attribute name as written in the document — {@code prefix:local} with the
   * prefix, the local name without — mirroring the non-namespace-aware phase-1 parser, which keeps
   * the qualified names as written.
   */
  private static String qualifiedName(javax.xml.namespace.QName name) {
    String prefix = name.getPrefix();
    return prefix == null || prefix.isEmpty()
        ? name.getLocalPart()
        : prefix + ":" + name.getLocalPart();
  }

  /**
   * The segments of a simple absolute rows path (e.g. {@code /countries/country} gives {@code
   * [countries, country]}), or {@code null} when the XPath is not a simple absolute path of element
   * names and therefore not streamable.
   */
  static List<String> simplePath(String rowsXpath) {
    if (rowsXpath == null || !SIMPLE_PATH.matcher(rowsXpath).matches()) {
      return null;
    }
    return List.of(rowsXpath.substring(1).split("/"));
  }

  /**
   * A hardened streaming reader: DTDs unsupported, external entities off — and a {@code DOCTYPE} is
   * refused outright by the callers on the DTD event, so a file can never make the parser read
   * another resource (no XXE).
   */
  private static XMLStreamReader newXmlStreamReader(InputStream in) {
    try {
      XMLInputFactory factory = XMLInputFactory.newInstance();
      factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
      factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
      return factory.createXMLStreamReader(in);
    } catch (XMLStreamException | IllegalArgumentException e) {
      throw new SourceException("The XML data source could not be configured securely.", e);
    }
  }

  /**
   * A hardened {@link DocumentBuilder}: secure processing on, DTDs disallowed, external entities
   * and external DTD loading disabled, XInclude off.
   */
  private static DocumentBuilder newDocumentBuilder() {
    try {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
      factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
      factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
      factory.setXIncludeAware(false);
      factory.setExpandEntityReferences(false);
      return factory.newDocumentBuilder();
    } catch (ParserConfigurationException e) {
      throw new SourceException("The XML data source could not be configured securely.", e);
    }
  }

  /**
   * Selects the record elements with the rows XPath. A valid XPath that selects no element fails
   * fast too: like a JSON rows pointer that does not point to an array, a typo must stop the boot
   * instead of silently serving not-found for every id.
   */
  private static List<Element> selectRows(Document document, String rowsXpath) {
    if (rowsXpath == null || rowsXpath.isBlank()) {
      throw new SourceException("The XML data source has no rows-xpath.", null);
    }
    NodeList nodes;
    try {
      nodes = (NodeList) compile(rowsXpath).evaluate(document, XPathConstants.NODESET);
    } catch (XPathExpressionException e) {
      throw new SourceException("The rows XPath '" + rowsXpath + "' could not be evaluated.", e);
    }
    List<Element> rows = new ArrayList<>();
    for (int i = 0; i < nodes.getLength(); i++) {
      if (nodes.item(i) instanceof Element element) {
        rows.add(element);
      }
    }
    if (rows.isEmpty()) {
      throw new SourceException(
          "The rows XPath '" + rowsXpath + "' selects no record elements.", null);
    }
    return rows;
  }

  /**
   * Compiles an XPath expression; a syntax error fails fast as a {@link SourceException}, so a typo
   * in the rows XPath, a mapping XPath or a subject-template placeholder stops the boot.
   */
  public static XPathExpression compile(String xpath) {
    try {
      return XPathFactory.newInstance().newXPath().compile(xpath);
    } catch (XPathExpressionException e) {
      throw new SourceException("The XPath '" + xpath + "' is not a valid XPath expression.", e);
    }
  }

  /**
   * Opens the XML file behind the location; see {@link #load(URI, String)} for the schemes.
   *
   * <p>Delegates the file-based schemes to {@link #filePath(URI)} so the reload check stats exactly
   * the file this method reads.
   */
  static InputStream open(URI url) throws IOException {
    Path path = filePath(url);
    if (path != null) {
      return Files.newInputStream(path);
    }
    String part = url.getSchemeSpecificPart();
    String resource = part.startsWith("/") ? part.substring(1) : part;
    InputStream in = XmlTable.class.getClassLoader().getResourceAsStream(resource);
    if (in == null) {
      throw new IOException("classpath resource not found: " + resource);
    }
    return in;
  }

  /**
   * The file system path of a file-based location — a plain path or a {@code file:} URL — or {@code
   * null} for a {@code classpath:} location, which has no file to stat. Any other scheme is
   * refused.
   */
  public static Path filePath(URI url) throws IOException {
    if (url.getScheme() == null) {
      return Paths.get(url.getPath());
    }
    if ("file".equals(url.getScheme())) {
      return Paths.get(url);
    }
    if ("classpath".equals(url.getScheme())) {
      return null;
    }
    throw new IOException("unsupported scheme for an XML data source: " + url.getScheme());
  }

  /**
   * The record elements the rows XPath selected, in document order.
   *
   * @throws IllegalStateException when the table is {@linkplain #materialised() not materialised} —
   *     stream the file through {@link #streamRows(URI, String, Consumer)} instead (mirroring the
   *     converged {@code rows()} contract of the CSV and JSON mirror modules, ADR 0103)
   */
  public List<Element> rows() {
    if (!materialised) {
      throw new IllegalStateException(
          "A non-materialised XML table holds no in-memory rows; stream the file through"
              + " XmlTable.streamRows instead.");
    }
    return rows;
  }

  /**
   * Whether {@link #rows()} holds every record element of the file: {@code true} when the file had
   * at most the configured maximum number of record elements (or when the rows XPath is not
   * streamable), {@code false} when it exceeded the threshold and nothing was retained (feature
   * 080).
   */
  public boolean materialised() {
    return materialised;
  }
}
