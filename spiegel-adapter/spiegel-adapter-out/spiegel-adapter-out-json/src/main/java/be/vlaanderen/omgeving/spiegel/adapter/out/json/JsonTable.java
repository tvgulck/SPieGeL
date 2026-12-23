package be.vlaanderen.omgeving.spiegel.adapter.out.json;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonPointer;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The records of a JSON data source (feature 045, FR-DS-02; feature 066, ADR 0094).
 *
 * <p>Two reading strategies, chosen per source through {@link JsonReaderSettings}. The
 * <strong>in-memory strategy</strong> reads the whole file once, at load time — the deliberate
 * phase-1 trade-off of ADR 0072, kept for small extracts and for {@code classpath:} locations,
 * which have no seekable file. The <strong>streaming strategy</strong> (feature 066) streams the
 * records array once and keeps only the <em>byte offset</em> of each record, so a large file never
 * has to fit in memory: a query seeks to the offsets of the matching records and parses only those.
 * Both strategies validate the same things — a missing or unreadable file, an invalid rows pointer,
 * a rows pointer that does not point to an array, an unparseable document, content trailing the
 * root value — and fail fast as a {@link SourceException}.
 *
 * <p>Feature 050 (phase 2) adds an opt-in reload: the repository re-reads the file through this
 * class when its modification time changed.
 */
public final class JsonTable {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final List<JsonNode> rows;
  private final List<Long> rowOffsets;

  private JsonTable(List<JsonNode> rows, List<Long> rowOffsets) {
    this.rows = rows == null ? null : List.copyOf(rows);
    this.rowOffsets = rowOffsets == null ? null : List.copyOf(rowOffsets);
  }

  /**
   * Whether the location is read with the streaming strategy under the given settings: a file-based
   * location larger than the threshold, never a {@code classpath:} location.
   *
   * @param url the location of the JSON file
   * @param settings the module-local reader settings; {@code null} resolves them
   * @return {@code true} when the source is streamed, {@code false} when it is read into memory
   * @throws SourceException when the url is missing, has an unsupported scheme or names a missing
   *     or unreadable file
   */
  public static boolean useStreaming(URI url, JsonReaderSettings settings) {
    return strategy(url, settings).streaming();
  }

  /** The strategy decision for a location: streaming or in-memory, and the file to seek in. */
  private record Strategy(boolean streaming, Path path) {}

  private static Strategy strategy(URI url, JsonReaderSettings settings) {
    if (url == null) {
      throw new SourceException("The JSON data source has no url.", null);
    }
    Path path = pathOf(url);
    if (path == null) {
      // A classpath: location has no seekable file: always the in-memory strategy.
      return new Strategy(false, null);
    }
    return new Strategy(
        sizeOf(path) > JsonReaderSettings.orResolve(settings).streamThresholdBytes(), path);
  }

  private static Path pathOf(URI url) {
    try {
      return filePath(url);
    } catch (IOException e) {
      throw new SourceException("The JSON data source could not be read.", e);
    }
  }

  private static long sizeOf(Path path) {
    try {
      return Files.size(path);
    } catch (IOException e) {
      throw new SourceException("The JSON data source could not be read.", e);
    }
  }

  /**
   * Loads the JSON file at the given location and selects the records array, with the module-local
   * settings resolved from the system property, the environment or the documented default (see
   * {@link JsonReaderSettings#resolve()}).
   *
   * @param url the location of the JSON file
   * @param rowsPointer the JSONPointer to the array holding the records
   * @return the parsed table
   * @throws SourceException when the file is missing, unreadable or unparseable, or when the rows
   *     pointer is invalid or does not point to an array
   */
  public static JsonTable load(URI url, String rowsPointer) {
    return load(url, rowsPointer, JsonReaderSettings.resolve());
  }

  /**
   * Loads the JSON file at the given location and selects the records array. A {@code classpath:}
   * URL is resolved against the class loader, a {@code file:} URL or a plain path against the file
   * system; any other scheme is refused. The {@code rowsPointer} is a JSONPointer to the array
   * holding the records (e.g. {@code /items}); a blank pointer takes the root node itself. A
   * file-based location larger than the settings' threshold is streamed: the returned table then
   * holds the byte offset of each record instead of the records themselves.
   *
   * @param url the location of the JSON file
   * @param rowsPointer the JSONPointer to the array holding the records
   * @param settings the module-local reader settings; {@code null} resolves them
   * @return the parsed table: one node per record (in-memory) or one offset per record (streaming)
   * @throws SourceException when the file is missing, unreadable or unparseable, or when the rows
   *     pointer is invalid or does not point to an array
   */
  public static JsonTable load(URI url, String rowsPointer, JsonReaderSettings settings) {
    if (useStreaming(url, settings)) {
      List<Long> offsets = new ArrayList<>();
      streamRows(url, rowsPointer, (offset, record) -> offsets.add(offset));
      return new JsonTable(null, offsets);
    }
    return loadInMemory(url, rowsPointer);
  }

  /**
   * Loads the JSON file with the in-memory strategy, regardless of the threshold — the phase-1 read
   * of ADR 0072, unchanged. The repository calls this after it decided on the in-memory strategy
   * itself, so the decision and the read cannot disagree about a file that grows in between;
   * callers that want the threshold to decide use {@link #load(URI, String, JsonReaderSettings)}.
   *
   * @param url the location of the JSON file (the schemes of {@link #load(URI, String)})
   * @param rowsPointer the JSONPointer to the array holding the records
   * @return the parsed table: one node per record of the array
   * @throws SourceException when the file is missing, unreadable or unparseable, or when the rows
   *     pointer is invalid or does not point to an array
   */
  public static JsonTable loadInMemory(URI url, String rowsPointer) {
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
    return new JsonTable(rows, null);
  }

  /**
   * Streams the records of the array the rows pointer selects, one record at a time, handing each
   * record's byte offset in the file and the record itself to the consumer; only one record is held
   * in memory at a time. The whole document is validated like the in-memory reader validates it: a
   * syntax error anywhere in the root value, or content trailing the root value, fails as a {@link
   * SourceException}.
   *
   * @param url the location of the JSON file (the schemes of {@link #load(URI, String)})
   * @param rowsPointer the JSONPointer to the array holding the records
   * @param consumer the consumer of each record and its byte offset in the file
   * @throws SourceException when the file is missing, unreadable or unparseable, or when the rows
   *     pointer is invalid or does not point to an array
   */
  public static void streamRows(URI url, String rowsPointer, RowConsumer consumer) {
    if (url == null) {
      throw new SourceException("The JSON data source has no url.", null);
    }
    try (InputStream in = open(url);
        JsonParser parser = MAPPER.createParser(in)) {
      List<String> segments = rowsSegments(rowsPointer);
      if (parser.nextToken() == null) {
        // An empty document resolves no pointer; the in-memory reader fails the same way (Jackson
        // 3 returns a MissingNode for empty input, which is not an array).
        throw notAnArray(rowsPointer);
      }
      matchRows(parser, segments, 0, rowsPointer, consumer);
      // The in-memory reader parses the whole document, so a syntax error anywhere in the root
      // value fails the boot here too.
      while (!parser.streamReadContext().inRoot()) {
        if (parser.nextToken() == null) {
          throw new SourceException("The JSON data source could not be read.", null);
        }
        parser.skipChildren();
      }
      // Content trailing the root value fails the boot too (Jackson 3 refuses trailing tokens).
      if (parser.nextToken() != null) {
        throw new SourceException("The JSON data source could not be read.", null);
      }
    } catch (IOException | JacksonException e) {
      throw new SourceException("The JSON data source could not be read.", e);
    }
  }

  /**
   * The segments of the rows pointer for streaming evaluation; an empty list for a blank pointer
   * (the root itself). The syntax is validated with {@link JsonPointer#compile(String)}, like the
   * in-memory reader validates it through {@code JsonNode.at}; the segments are then split per RFC
   * 6901 ({@code ~1} becomes {@code /}, then {@code ~0} becomes {@code ~}).
   */
  private static List<String> rowsSegments(String rowsPointer) {
    if (rowsPointer == null || rowsPointer.isBlank()) {
      return List.of();
    }
    try {
      JsonPointer.compile(rowsPointer);
    } catch (IllegalArgumentException e) {
      throw new SourceException(
          "The rows pointer '" + rowsPointer + "' is not a valid JSONPointer.", e);
    }
    List<String> segments = new ArrayList<>();
    for (String segment : rowsPointer.substring(1).split("/", -1)) {
      segments.add(segment.replace("~1", "/").replace("~0", "~"));
    }
    return segments;
  }

  /**
   * Matches the value at the parser's current token against the pointer segments. When all segments
   * match, the value must be the records array, whose elements are handed to the consumer one at a
   * time with their byte offset in the file. Any mismatch — a missing segment, a scalar where an
   * object or array was expected, a value that is not an array at the end of the pointer — fails as
   * a {@link SourceException}, like the in-memory reader's {@code JsonNode.at}.
   */
  private static void matchRows(
      JsonParser parser,
      List<String> segments,
      int index,
      String rowsPointer,
      RowConsumer consumer) {
    if (index == segments.size()) {
      if (parser.currentToken() != JsonToken.START_ARRAY) {
        throw notAnArray(rowsPointer);
      }
      while (parser.nextToken() != JsonToken.END_ARRAY) {
        long offset = parser.currentTokenLocation().getByteOffset();
        // Read exactly one record; readValueAsTree does not check for trailing tokens, unlike
        // ObjectMapper.readTree(JsonParser) — Jackson 3 refuses trailing tokens by default.
        JsonNode record = (JsonNode) parser.readValueAsTree();
        consumer.accept(offset, record);
      }
      return;
    }
    String segment = segments.get(index);
    JsonToken token = parser.currentToken();
    if (token == JsonToken.START_OBJECT) {
      while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
        String name = parser.currentName();
        parser.nextToken();
        if (name.equals(segment)) {
          matchRows(parser, segments, index + 1, rowsPointer, consumer);
          return;
        }
        parser.skipChildren();
      }
      throw notAnArray(rowsPointer);
    }
    if (token == JsonToken.START_ARRAY) {
      int wanted = arrayIndex(segment, rowsPointer);
      int current = 0;
      while (parser.nextToken() != JsonToken.END_ARRAY) {
        if (current == wanted) {
          matchRows(parser, segments, index + 1, rowsPointer, consumer);
          return;
        }
        parser.skipChildren();
        current++;
      }
      throw notAnArray(rowsPointer);
    }
    // A scalar value cannot hold further segments: the pointer does not resolve.
    throw notAnArray(rowsPointer);
  }

  /**
   * The array index of a pointer segment; RFC 6901 allows {@code 0} or a non-zero digit followed by
   * digits, so a leading zero, a non-numeric segment (such as {@code -}) or an out-of-range index
   * does not resolve, like the in-memory reader's {@code JsonNode.at}.
   */
  private static int arrayIndex(String segment, String rowsPointer) {
    if (segment.isEmpty() || (segment.length() > 1 && segment.charAt(0) == '0')) {
      throw notAnArray(rowsPointer);
    }
    for (int i = 0; i < segment.length(); i++) {
      if (!Character.isDigit(segment.charAt(i))) {
        throw notAnArray(rowsPointer);
      }
    }
    try {
      return Integer.parseInt(segment);
    } catch (NumberFormatException e) {
      throw notAnArray(rowsPointer);
    }
  }

  private static SourceException notAnArray(String rowsPointer) {
    return new SourceException(
        "The rows pointer '" + rowsPointer + "' does not point to an array of records.", null);
  }

  /**
   * Reads the single record at the given byte offset in the file (the streaming strategy's query
   * path). A file that changed since the offsets were collected fails loudly as a {@link
   * SourceException} instead of serving the wrong record.
   *
   * @param path the file to seek in
   * @param offset the byte offset of the record's first token
   * @return the parsed record
   * @throws SourceException when the file cannot be read or the offset does not hold a record
   */
  public static JsonNode readRow(Path path, long offset) {
    try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
      channel.position(offset);
      try (InputStream in = Channels.newInputStream(channel);
          JsonParser parser = MAPPER.createParser(in)) {
        if (parser.nextToken() == null) {
          throw new SourceException("The JSON data source could not be read.", null);
        }
        return (JsonNode) parser.readValueAsTree();
      }
    } catch (IOException | JacksonException e) {
      throw new SourceException("The JSON data source could not be read.", e);
    }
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

  /** Whether this table was read with the streaming strategy (feature 066). */
  public boolean isStreaming() {
    return rowOffsets != null;
  }

  /**
   * The records of the array the rows pointer selected, in file order (the in-memory strategy
   * only).
   *
   * @throws IllegalStateException when this table was streamed; use {@link #rowOffsets()} and
   *     {@link #readRow(Path, long)} instead
   */
  public List<JsonNode> rows() {
    if (rows == null) {
      throw new IllegalStateException(
          "A streaming JSON table holds no in-memory rows; use rowOffsets() and readRow(Path,"
              + " long).");
    }
    return rows;
  }

  /**
   * The byte offset of each record in the file, in file order (the streaming strategy only).
   *
   * @throws IllegalStateException when this table was read into memory; use {@link #rows()} instead
   */
  public List<Long> rowOffsets() {
    if (rowOffsets == null) {
      throw new IllegalStateException("An in-memory JSON table holds no row offsets; use rows().");
    }
    return rowOffsets;
  }

  /** The consumer of a streamed record: the record's byte offset in the file and the record. */
  @FunctionalInterface
  public interface RowConsumer {
    void accept(long offset, JsonNode record);
  }
}
