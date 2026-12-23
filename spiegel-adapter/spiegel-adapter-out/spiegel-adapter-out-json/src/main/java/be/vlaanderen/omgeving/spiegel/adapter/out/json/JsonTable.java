package be.vlaanderen.omgeving.spiegel.adapter.out.json;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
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
 * phase-1 trade-off of ADR 0072, kept for small extracts. The <strong>streaming strategy</strong>
 * (feature 066) streams the records array once and keeps only the <em>byte offset</em> of each
 * record, so a large file never has to fit in memory: a query seeks to the offsets of the matching
 * records and parses only those. Both strategies validate the same things — a missing or unreadable
 * file, an invalid rows pointer, a rows pointer that does not point to an array, an unparseable
 * document, content trailing the root value — and fail fast as a {@link SourceException}.
 *
 * <p>Feature 075 (ADR 0103) extends the threshold to {@code classpath:} locations, which ADR 0094
 * kept in memory always because they have no seekable file: a {@code classpath:} resource above the
 * threshold is now <strong>spooled to a temporary file</strong> once, and the streaming strategy
 * applies to the spool exactly as it would to a file — see {@link #resolveSource(URI,
 * JsonReaderSettings)}. A resource at or below the threshold keeps the in-memory read untouched.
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
   * Whether the location is read with the streaming strategy under the given settings: a location
   * larger than the threshold, whatever its scheme (feature 075, ADR 0103 — a {@code classpath:}
   * location used to keep the in-memory read always, ADR 0094). The decision is by size, uniformly;
   * a {@code classpath:} resource has no seekable file, so its size is measured by spooling it to a
   * temporary file, which is deleted again after the decision — call {@link #resolveSource(URI,
   * JsonReaderSettings)} when the spool itself is needed.
   *
   * @param url the location of the JSON file
   * @param settings the module-local reader settings; {@code null} resolves them
   * @return {@code true} when the source is streamed, {@code false} when it is read into memory
   * @throws SourceException when the url is missing, has an unsupported scheme or names a missing
   *     or unreadable file or resource
   */
  public static boolean useStreaming(URI url, JsonReaderSettings settings) {
    Source source = resolveSource(url, settings);
    if (source.spooled()) {
      // The decision only: the spool itself belongs to the caller of resolveSource.
      deleteQuietly(source.path());
    }
    return source.streaming();
  }

  /**
   * The effective read source of a location under the reader settings (feature 075, ADR 0103).
   *
   * @param streaming whether the location is read with the streaming strategy
   * @param path the file to read and seek in when {@code streaming}; {@code null} when the location
   *     is read into memory
   * @param spooled whether {@code path} is a temporary spool of a {@code classpath:} resource,
   *     registered delete-on-exit; a caller that keeps the spool should delete it when done
   */
  public record Source(boolean streaming, Path path, boolean spooled) {}

  /**
   * Resolves the effective read source of a location: the strategy decision and the file to read
   * and seek in. A file-based location decides by its size and reads its own file. A {@code
   * classpath:} location has no seekable file (ADR 0094): a resource above the threshold is spooled
   * to a temporary file and the streaming strategy applies to the spool exactly as it would to a
   * file (feature 075, ADR 0103); a resource at or below the threshold keeps the in-memory read and
   * leaves no spool behind.
   *
   * @param url the location of the JSON file
   * @param settings the module-local reader settings; {@code null} resolves them
   * @return the effective read source
   * @throws SourceException when the url is missing, has an unsupported scheme or names a missing
   *     or unreadable file or resource
   */
  public static Source resolveSource(URI url, JsonReaderSettings settings) {
    JsonReaderSettings resolved = JsonReaderSettings.orResolve(settings);
    if (url == null) {
      throw new SourceException("The JSON data source has no url.", null);
    }
    Path path = pathOf(url);
    if (path != null) {
      boolean streaming = sizeOf(path) > resolved.streamThresholdBytes();
      return new Source(streaming, streaming ? path : null, false);
    }
    Path spool = spool(url, resolved.streamThresholdBytes());
    return spool != null ? new Source(true, spool, true) : new Source(false, null, false);
  }

  /**
   * Spools a {@code classpath:} resource to a temporary file when it exceeds the threshold, so the
   * streaming strategy has a seekable file to work on (feature 075, ADR 0103 — the later phase ADR
   * 0094 named). Returns {@code null} when the resource is at or below the threshold: the in-memory
   * read then applies and the caller reads the location itself. The decision holds at most the
   * threshold of raw bytes in memory — the same bound the in-memory read works with — and a
   * resource beyond it is copied whole to the temporary file, which is registered delete-on-exit.
   *
   * @param url a {@code classpath:} location
   * @param thresholdBytes the stream threshold in bytes
   * @return the temporary file holding the whole resource, or {@code null} when the resource is at
   *     or below the threshold
   * @throws SourceException when the url is missing, is not a {@code classpath:} location, or names
   *     a missing or unreadable resource
   */
  private static Path spool(URI url, long thresholdBytes) {
    if (url == null) {
      throw new SourceException("The JSON data source has no url.", null);
    }
    try {
      if (filePath(url) != null) {
        throw new SourceException(
            "A file-based JSON data source is already seekable and needs no spool.", null);
      }
    } catch (IOException e) {
      throw new SourceException("The JSON data source could not be read.", e);
    }
    try (InputStream in = open(url)) {
      ByteArrayOutputStream head = new ByteArrayOutputStream();
      byte[] chunk = new byte[8192];
      long total = 0;
      int read;
      // Buffer the resource while it may still be at or below the threshold.
      while (total <= thresholdBytes && (read = in.read(chunk)) != -1) {
        head.write(chunk, 0, read);
        total += read;
      }
      if (total <= thresholdBytes) {
        // The resource ended within the threshold: no spool, the in-memory read applies.
        return null;
      }
      // Above the threshold: spool what was buffered plus the rest to a temporary file.
      Path temp = Files.createTempFile("spiegel-json-spool-", ".json");
      boolean keep = false;
      try (OutputStream out = Files.newOutputStream(temp)) {
        head.writeTo(out);
        while ((read = in.read(chunk)) != -1) {
          out.write(chunk, 0, read);
        }
        keep = true;
      } finally {
        if (!keep) {
          Files.deleteIfExists(temp);
        }
      }
      temp.toFile().deleteOnExit();
      return temp;
    } catch (IOException e) {
      throw new SourceException("The JSON data source could not be read.", e);
    }
  }

  /**
   * Deletes a temporary spool, ignoring a failure — the file is registered delete-on-exit, so
   * nothing lasting leaks.
   */
  private static void deleteQuietly(Path path) {
    try {
      Files.deleteIfExists(path);
    } catch (IOException e) {
      // Ignored: delete-on-exit still applies.
    }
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
   * location larger than the settings' threshold is streamed: the returned table then holds the
   * byte offset of each record instead of the records themselves. A {@code classpath:} resource
   * above the threshold is spooled to a temporary file for the read (feature 075, ADR 0103); the
   * spool is deleted before the load returns, so the offsets of such a table are transient — a
   * repository that seeks spools the location itself through {@link #resolveSource(URI,
   * JsonReaderSettings)} and keeps its spool.
   *
   * @param url the location of the JSON file
   * @param rowsPointer the JSONPointer to the array holding the records
   * @param settings the module-local reader settings; {@code null} resolves them
   * @return the parsed table: one node per record (in-memory) or one offset per record (streaming)
   * @throws SourceException when the file is missing, unreadable or unparseable, or when the rows
   *     pointer is invalid or does not point to an array
   */
  public static JsonTable load(URI url, String rowsPointer, JsonReaderSettings settings) {
    Source source = resolveSource(url, settings);
    if (!source.streaming()) {
      // At or below the threshold — a small file or a small classpath: resource: the phase-1
      // in-memory read, unchanged.
      return loadInMemory(url, rowsPointer);
    }
    List<Long> offsets = new ArrayList<>();
    URI readUrl = source.spooled() ? source.path().toUri() : url;
    try {
      streamRows(readUrl, rowsPointer, (offset, record) -> offsets.add(offset));
      return new JsonTable(null, offsets);
    } finally {
      if (source.spooled()) {
        // The load validates and counts; it keeps no spool. A repository that seeks spools the
        // location itself through resolveSource and keeps its spool.
        deleteQuietly(source.path());
      }
    }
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
