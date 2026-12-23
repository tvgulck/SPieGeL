package be.vlaanderen.omgeving.spiegel.adapter.out.xml;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpression;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * The records of an XML data source, loaded into memory (feature 057, FR-DS-02, phase 1).
 *
 * <p>Phase 1 deliberately reads the whole file into memory once, at construction time: the files
 * behind a declarative mapping are small, read-only extracts, and an in-memory table keeps the
 * repository simple and fast. A missing or unreadable file fails fast as a {@link SourceException}
 * instead of failing every request later. The same opt-in {@code reloadSeconds} as the JSON source
 * (feature 050) re-reads the file through this class when its modification time changed. A later
 * phase can swap this for a streaming or indexed reader without changing the port.
 *
 * <p>The parser is the JDK-builtin {@link DocumentBuilder}, hardened with secure processing: DTDs
 * are disallowed outright ({@code disallow-doctype-decl}), external general and parameter entities
 * and external DTD loading are disabled, and XInclude is off, so a file can never make the parser
 * read another resource (no XXE). A file that nevertheless carries a {@code DOCTYPE} fails fast.
 */
public final class XmlTable {

  private final List<Element> rows;

  private XmlTable(List<Element> rows) {
    this.rows = List.copyOf(rows);
  }

  /**
   * Loads the XML file at the given location and selects the record elements. A {@code classpath:}
   * URL is resolved against the class loader, a {@code file:} URL or a plain path against the file
   * system; any other scheme is refused. The {@code rowsXpath} is an XPath expression that selects
   * the record elements (e.g. {@code /countries/country}).
   *
   * @param url the location of the XML file
   * @param rowsXpath the XPath selecting the record elements
   * @return the parsed table: one element per record
   * @throws SourceException when the file is missing, unreadable or unparseable, when the rows
   *     XPath is missing, invalid or selects no record elements
   */
  public static XmlTable load(URI url, String rowsXpath) {
    if (url == null) {
      throw new SourceException("The XML data source has no url.", null);
    }
    Document document;
    try (InputStream in = open(url)) {
      document = newDocumentBuilder().parse(in);
    } catch (IOException | SAXException e) {
      throw new SourceException("The XML data source could not be read.", e);
    }
    return new XmlTable(selectRows(document, rowsXpath));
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

  /** The record elements the rows XPath selected, in document order. */
  public List<Element> rows() {
    return rows;
  }
}
