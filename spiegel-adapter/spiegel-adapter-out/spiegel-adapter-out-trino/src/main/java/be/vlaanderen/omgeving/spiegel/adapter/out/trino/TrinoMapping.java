package be.vlaanderen.omgeving.spiegel.adapter.out.trino;

import be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository.TrinoColumnMapping;
import be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository.TrinoIdColumnCast;
import java.util.List;

/**
 * The adapter's own table mapping (ADR 0028, decision 4): the bootstrap maps the YAML properties of
 * a {@code trino} data source to this type, so the adapter never depends on the bootstrap's
 * configuration records.
 *
 * @param table the name of the table to read, fully qualified ({@code catalog.schema.table}) or
 *     schema-qualified ({@code schema.table})
 * @param subjectTemplate the subject IRI template of a row, with {@code {column}} placeholders
 *     replaced by the row's column values, e.g. {@code https://example.org/id/{code}}; the
 *     placeholders double as the id columns of the lookup ({@code WHERE <column> = ?})
 * @param columns the column-to-predicate mappings
 * @param idColumnCasts the explicit casts declared for id columns (feature 076, ADR 0104), appended
 *     at the END of the record per the insertion-position rule; a numeric id column declares its
 *     SQL type here so the lookup generates an explicit cast instead of comparing the column to a
 *     varchar parameter; empty since feature 049 until a cast is declared
 */
public record TrinoMapping(
    String table,
    String subjectTemplate,
    List<TrinoColumnMapping> columns,
    List<TrinoIdColumnCast> idColumnCasts) {

  public TrinoMapping {
    if (columns == null) {
      columns = List.of();
    }
    if (idColumnCasts == null) {
      idColumnCasts = List.of();
    }
  }

  /**
   * Kept so existing callers — the bootstrap wiring of feature 049 — keep compiling unchanged: a
   * mapping without declared id-column casts, which behaves exactly as before (feature 076, ADR
   * 0104).
   */
  public TrinoMapping(String table, String subjectTemplate, List<TrinoColumnMapping> columns) {
    this(table, subjectTemplate, columns, List.of());
  }
}
