package be.vlaanderen.omgeving.spiegel.adapter.out.csv;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The rows of a CSV data source, loaded into memory up to a threshold (feature 043, FR-DS-02, phase
 * 1; feature 050, phase 2; feature 065, phase 3).
 *
 * <p>Phase 1 deliberately read the whole file into memory once, at construction time: the files
 * behind a declarative mapping are small, read-only extracts, and an in-memory table keeps the
 * repository simple and fast. Feature 065 keeps that fast path for small files but bounds it:
 * {@link #load(java.net.URI)} still parses the whole file in one pass — so a missing, unreadable or
 * unparseable file still fails fast as a {@link SourceException} — yet retains at most {@link
 * #DEFAULT_MAX_IN_MEMORY_ROWS} data rows. A file with more rows than the threshold yields a table
 * that is {@linkplain #materialised() not materialised}: the header is available, {@link #rows()}
 * refuses, and the repository answers queries by streaming the file through {@link CsvReader}
 * instead, so a large file no longer has to fit in memory. Feature 050 (phase 2) adds an opt-in
 * reload: the repository re-reads the file through this class when its modification time changed.
 * Feature 075 (ADR 0103) converges the error contract with the JSON mirror module: {@link #rows()}
 * on a non-materialised table throws {@link IllegalStateException}, where it formerly returned an
 * empty list — a silent empty answer was a trap, and no caller is affected because the repository
 * guards on {@link #materialised()}.
 */
public final class CsvTable {

  /**
   * The default maximum number of data rows {@link #load(java.net.URI)} holds in memory; a file
   * with more data rows is read streaming (feature 065). Module-local setting with a documented
   * default: the bootstrap wiring does not carry it, so every existing configuration gets this
   * default; {@link #load(java.net.URI, int)} and the repository's extra constructor overload
   * accept an explicit value.
   */
  public static final int DEFAULT_MAX_IN_MEMORY_ROWS = 50_000;

  private final List<String> header;
  private final List<Map<String, String>> rows;
  private final boolean materialised;

  private CsvTable(List<String> header, List<Map<String, String>> rows, boolean materialised) {
    this.header = List.copyOf(header);
    this.rows = List.copyOf(rows);
    this.materialised = materialised;
  }

  /**
   * Loads the CSV file at the given location with the {@link #DEFAULT_MAX_IN_MEMORY_ROWS default
   * threshold}.
   *
   * @param url the location of the CSV file
   * @return the parsed table; {@link #materialised()} tells whether {@link #rows()} holds every
   *     data row
   * @throws SourceException when the file is missing, unreadable or unparseable
   */
  public static CsvTable load(URI url) {
    return load(url, DEFAULT_MAX_IN_MEMORY_ROWS);
  }

  /**
   * Loads the CSV file at the given location. A {@code classpath:} URL is resolved against the
   * class loader, a {@code file:} URL or a plain path against the file system; any other scheme is
   * refused. The whole file is parsed in one pass, but at most {@code maxInMemoryRows} data rows
   * are retained: when the file has more data rows, the retained rows are discarded and the
   * returned table is {@linkplain #materialised() not materialised} — its {@link #rows()} refuses
   * and the caller is expected to stream the file through {@link CsvReader} instead.
   *
   * @param url the location of the CSV file
   * @param maxInMemoryRows the maximum number of data rows to hold in memory; {@code 0} always
   *     streams
   * @return the parsed table: the header names and, when materialised, one value map per data row
   * @throws SourceException when the file is missing, unreadable or unparseable, or {@code
   *     maxInMemoryRows} is negative
   */
  public static CsvTable load(URI url, int maxInMemoryRows) {
    if (maxInMemoryRows < 0) {
      throw new SourceException("The CSV data source has a negative max-in-memory-rows.", null);
    }
    CollectingListener listener = new CollectingListener(maxInMemoryRows);
    CsvReader.stream(url, listener);
    return new CsvTable(listener.header(), listener.rows(), listener.materialised());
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

  /**
   * The data rows, each a map of column name to cell value ({@code null} when absent).
   *
   * @throws IllegalStateException when the table is {@linkplain #materialised() not materialised} —
   *     stream the file through {@link CsvReader} instead (feature 075, ADR 0103: converged with
   *     the JSON mirror's {@code rows()} contract; formerly an empty list was returned)
   */
  public List<Map<String, String>> rows() {
    if (!materialised) {
      throw new IllegalStateException(
          "A non-materialised CSV table holds no in-memory rows; stream the file through CsvReader"
              + " instead.");
    }
    return rows;
  }

  /**
   * Whether {@link #rows()} holds every data row of the file: {@code true} when the file had at
   * most the configured maximum number of data rows, {@code false} when it exceeded the threshold
   * and the rows were discarded (feature 065).
   */
  public boolean materialised() {
    return materialised;
  }

  /**
   * Collects the header and the data rows of a streamed file, retaining at most {@code
   * maxInMemoryRows} rows; beyond the threshold the retained rows are discarded and the table is
   * marked not materialised, while the parse continues so a malformed file still fails the load.
   */
  private static final class CollectingListener implements CsvRowListener {

    private final int maxInMemoryRows;
    private List<String> header = List.of();
    private final List<Map<String, String>> rows = new ArrayList<>();
    private int rowCount;
    private boolean materialised = true;

    private CollectingListener(int maxInMemoryRows) {
      this.maxInMemoryRows = maxInMemoryRows;
    }

    @Override
    public void onHeader(List<String> header) {
      this.header = header;
    }

    @Override
    public void onRow(Map<String, String> row) {
      rowCount++;
      if (rowCount <= maxInMemoryRows) {
        rows.add(row);
      } else if (materialised) {
        // The first row beyond the threshold: discard what was retained and stream from now on.
        materialised = false;
        rows.clear();
      }
    }

    private List<String> header() {
      return header;
    }

    private List<Map<String, String>> rows() {
      return rows;
    }

    private boolean materialised() {
      return materialised;
    }
  }
}
