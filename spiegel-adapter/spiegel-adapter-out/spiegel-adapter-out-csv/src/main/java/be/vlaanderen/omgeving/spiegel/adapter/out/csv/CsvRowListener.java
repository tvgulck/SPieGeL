package be.vlaanderen.omgeving.spiegel.adapter.out.csv;

import java.util.List;
import java.util.Map;

/**
 * A listener that {@link CsvReader#stream(java.net.URI, CsvRowListener)} notifies while parsing a
 * CSV file, so a caller can act on every row without holding the whole file in memory (feature 065,
 * FR-DS-02, phase 3).
 *
 * <p>{@link #onHeader(List)} is called once, before the first row, with the column names of the
 * header record in file order; {@link #onRow(Map)} is then called once per data row, in file order,
 * with a map of column name to cell value ({@code null} when the cell is absent). The default
 * {@code onHeader} does nothing, so a caller that only needs the rows can be a lambda.
 */
@FunctionalInterface
public interface CsvRowListener {

  /** Called once with the header names, before the first {@link #onRow(Map)} call. */
  default void onHeader(List<String> header) {}

  /** Called once per data row, in file order. */
  void onRow(Map<String, String> row);
}
