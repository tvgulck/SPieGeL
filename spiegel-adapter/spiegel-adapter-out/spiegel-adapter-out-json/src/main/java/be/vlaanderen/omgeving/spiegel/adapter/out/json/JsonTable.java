package be.vlaanderen.omgeving.spiegel.adapter.out.json;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The records of a JSON data source, loaded into memory (feature 045, FR-DS-02, phase 1).
 *
 * <p>Phase 1 deliberately reads the whole file into memory once, at construction time: the files
 * behind a declarative mapping are small, read-only extracts, and an in-memory table keeps the
 * repository simple and fast. A missing or unreadable file fails fast as a {@link SourceException}
 * instead of failing every request later. Feature 050 (phase 2) adds an opt-in reload: the
 * repository re-reads the file through this class when its modification time changed. A later phase
 * can swap this for a streaming or indexed reader without changing the port.
 */
public final class JsonTable {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final List<JsonNode> rows;

  private JsonTable(List<JsonNode> rows) {
    this.rows = List.copyOf(rows);
  }

  /**
   * Loads the JSON file at the given location and selects the records array. A {@code classpath:}
   * URL is resolved against the class loader, a {@code file:} URL or a plain path against the file
   * system; any other scheme is refused. The {@code rowsPointer} is a JSONPointer to the array
   * holding the records (e.g. {@code /items}); a blank pointer takes the root node itself.
   *
   * @param url the location of the JSON file
   * @param rowsPointer the JSONPointer to the array holding the records
   * @return the parsed table: one node per record of the array
   * @throws SourceException when the file is missing, unreadable or unparseable, or when the rows
   *     pointer is invalid or does not point to an array
   */
  public static JsonTable load(URI url, String rowsPointer) {
    if (url == null) {
      throw new SourceException("The JSON data source has no url.", null);
    }
    JsonNode root;
    try (InputStream in = open(url)) {
      root = MAPPER.readTree(in);
    } catch (IOException | JacksonException e) {
      throw new SourceException("The JSON data source could not be read.", e);
    }
    if (root == null) {
      throw new SourceException("The JSON data source is empty.", null);
    }
    JsonNode array;
    try {
      array = rowsPointer == null || rowsPointer.isBlank() ? root : root.at(rowsPointer);
    } catch (IllegalArgumentException e) {
      throw new SourceException(
          "The rows pointer '" + rowsPointer + "' is not a valid JSONPointer.", e);
    }
    if (!array.isArray()) {
      throw new SourceException(
          "The rows pointer '" + rowsPointer + "' does not point to an array of records.", null);
    }
    List<JsonNode> rows = new ArrayList<>();
    for (JsonNode row : array) {
      rows.add(row);
    }
    return new JsonTable(rows);
  }

  /**
   * Opens the JSON file behind the location; see {@link #load(URI, String)} for the schemes.
   *
   * <p>Delegates the file-based schemes to {@link #filePath(URI)} so the reload check of feature
   * 050 stats exactly the file this method reads.
   */
  static InputStream open(URI url) throws IOException {
    Path path = filePath(url);
    if (path != null) {
      return Files.newInputStream(path);
    }
    String part = url.getSchemeSpecificPart();
    String resource = part.startsWith("/") ? part.substring(1) : part;
    InputStream in = JsonTable.class.getClassLoader().getResourceAsStream(resource);
    if (in == null) {
      throw new IOException("classpath resource not found: " + resource);
    }
    return in;
  }

  /**
   * The file system path of a file-based location — a plain path or a {@code file:} URL — or {@code
   * null} for a {@code classpath:} location, which has no file to stat (feature 050). Any other
   * scheme is refused.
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
    throw new IOException("unsupported scheme for a JSON data source: " + url.getScheme());
  }

  /** The records of the array the rows pointer selected, in file order. */
  public List<JsonNode> rows() {
    return rows;
  }
}
