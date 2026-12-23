package be.vlaanderen.omgeving.spiegel.adapter.out.trino;

import be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository.TrinoColumnMapping;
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
 */
public record TrinoMapping(String table, String subjectTemplate, List<TrinoColumnMapping> columns) {

  public TrinoMapping {
    if (columns == null) {
      columns = List.of();
    }
  }
}
