package be.vlaanderen.omgeving.spiegel.adapter.out.csv;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * The rows of a CSV data source, loaded into memory (feature 043, FR-DS-02, phase 1).
 *
 * <p>Phase 1 deliberately reads the whole file into memory once, at construction time: the files
 * behind a declarative mapping are small, read-only extracts, and an in-memory table keeps the
 * repository simple and fast. A missing or unreadable file fails fast as a {@link SourceException}
 * instead of failing every request later. Feature 050 (phase 2) adds an opt-in reload: the
 * repository re-reads the file through this class when its modification time changed. A later phase
 * can swap this for a streaming or indexed reader without changing the port.
 */
public final class CsvTable {

  private final List<String> header;
  private final List<Map<String, String>> rows;

  private CsvTable(List<String> header, List<Map<String, String>> rows) {
    this.header = List.copyOf(header);
    this.rows = List.copyOf(rows);
  }

  /**
   * Loads the CSV file at the given location. A {@code classpath:} URL is resolved against the
   * class loader, a {@code file:} URL or a plain path against the file system; any other scheme is
   * refused.
   *
   * @param url the location of the CSV file
   * @return the parsed table: the header names and one value map per data row
   * @throws SourceException when the file is missing, unreadable or unparseable
   */
  public static CsvTable load(URI url) {
    if (url == null) {
      throw new SourceException("The CSV data source has no url.", null);
    }
    try (InputStream in = open(url);
        Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8);
        CSVParser parser =
            CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get().parse(reader)) {
      List<String> header = new ArrayList<>(parser.getHeaderNames());
      List<Map<String, String>> rows = new ArrayList<>();
      for (CSVRecord record : parser) {
        Map<String, String> row = new LinkedHashMap<>();
        for (String name : header) {
          row.put(name, record.isMapped(name) && record.isSet(name) ? record.get(name) : null);
        }
        rows.add(row);
      }
      return new CsvTable(header, rows);
    } catch (IOException | IllegalArgumentException e) {
      throw new SourceException("The CSV data source could not be read.", e);
    }
  }

  /**
   * Opens the CSV file behind the location; see {@link #load(URI)} for the supported schemes.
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
    InputStream in = CsvTable.class.getClassLoader().getResourceAsStream(resource);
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
    throw new IOException("unsupported scheme for a CSV data source: " + url.getScheme());
  }

  /** The column names of the header record, in file order. */
  public List<String> header() {
    return header;
  }

  /** The data rows, each a map of column name to cell value ({@code null} when absent). */
  public List<Map<String, String>> rows() {
    return rows;
  }
}
