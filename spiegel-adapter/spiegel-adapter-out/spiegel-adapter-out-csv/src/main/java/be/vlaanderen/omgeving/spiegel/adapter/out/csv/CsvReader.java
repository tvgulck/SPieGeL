package be.vlaanderen.omgeving.spiegel.adapter.out.csv;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * A streaming reader for a CSV data source (feature 065, FR-DS-02, phase 3): the file is parsed
 * record by record and every row is handed to a {@link CsvRowListener}, so a large file never has
 * to fit in memory. This is the low-level reading the threshold-based {@link CsvTable#load} and the
 * streamed queries of the repository build on; the scheme resolution stays in {@link
 * CsvTable#open(java.net.URI)} / {@link CsvTable#filePath(java.net.URI)}, so the reader reads
 * exactly the file those methods resolve.
 *
 * <p>A missing or unreadable file, and any parse failure — including one raised while iterating the
 * records, which commons-csv surfaces as an {@link UncheckedIOException} — fails as a {@link
 * SourceException}, the same fail-fast contract {@link CsvTable#load(java.net.URI)} has always
 * documented.
 */
public final class CsvReader {

  private CsvReader() {}

  /**
   * Streams the CSV file at the given location: {@link CsvRowListener#onHeader(List)} is called
   * once with the header names, then {@link CsvRowListener#onRow(Map)} once per data row, in file
   * order. Nothing is retained beyond the current record. A {@code classpath:} URL is resolved
   * against the class loader, a {@code file:} URL or a plain path against the file system; any
   * other scheme is refused.
   *
   * @param url the location of the CSV file
   * @param listener the listener that receives the header and every row
   * @throws SourceException when the file is missing, unreadable or unparseable
   */
  public static void stream(URI url, CsvRowListener listener) {
    if (url == null) {
      throw new SourceException("The CSV data source has no url.", null);
    }
    try (InputStream in = CsvTable.open(url);
        Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8);
        CSVParser parser =
            CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get().parse(reader)) {
      List<String> header = new ArrayList<>(parser.getHeaderNames());
      listener.onHeader(List.copyOf(header));
      for (CSVRecord record : parser) {
        Map<String, String> row = new LinkedHashMap<>();
        for (String name : header) {
          row.put(name, record.isMapped(name) && record.isSet(name) ? record.get(name) : null);
        }
        listener.onRow(row);
      }
    } catch (UncheckedIOException e) {
      // A parse failure raised while iterating the records; commons-csv wraps it because the
      // iterator cannot throw a checked exception.
      throw new SourceException(
          "The CSV data source could not be read.", e.getCause() != null ? e.getCause() : e);
    } catch (IOException | IllegalArgumentException e) {
      throw new SourceException("The CSV data source could not be read.", e);
    }
  }
}
