package be.vlaanderen.omgeving.spiegel.config;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * A read-only data source, declared once under {@code spiegel.data-sources} and shared between
 * tenants.
 *
 * @param kind the kind of store; {@code sparql} (feature 001), {@code csv} (feature 043, FR-DS-02)
 *     and {@code json} (feature 045, FR-DS-02) are supported
 * @param url the URL of the data source, for example a SPARQL endpoint; for kinds {@code csv} and
 *     {@code json} a file path or a {@code classpath:} location of the file
 * @param credentialKey key of the read-only credentials in the platform's secret store (ADR 0028,
 *     decision 6); never the secret itself. Used for callers at the {@code public} level, and as
 *     the fallback for levels without their own key
 * @param timeout time-out per query; defaults to 10 seconds (spec 001, AC-5.5)
 * @param levelCredentialKeys per-access-level credential keys (FR-AC-03): access level name (e.g.
 *     {@code INTERNAL}) to a key in the secret store; a caller at a level uses that level's
 *     read-only credentials, falling back to {@code credentialKey}
 * @param mapping the column-to-predicate mapping of a {@code csv} data source (feature 043,
 *     FR-DS-02); {@code null} for other kinds. Appended at the END of the record, per the
 *     insertion-position rule
 * @param jsonMapping the pointer-to-predicate mapping of a {@code json} data source (feature 045,
 *     FR-DS-02); {@code null} for other kinds. Appended at the END of the record, per the
 *     insertion-position rule; a separate component next to {@code mapping}, so the csv mapping
 *     keeps working unchanged (ADR 0072)
 */
public record DataSourceProperties(
    String kind,
    URI url,
    String credentialKey,
    Duration timeout,
    Map<String, String> levelCredentialKeys,
    CsvMapping mapping,
    JsonMapping jsonMapping) {

  public DataSourceProperties {
    if (timeout == null) {
      timeout = Duration.ofSeconds(10);
    }
    if (levelCredentialKeys == null) {
      levelCredentialKeys = Map.of();
    }
  }

  /**
   * The declarative mapping of a CSV file to Linked Data (feature 043, FR-DS-02): the subject
   * template renders the subject IRI of every row, the column mappings turn cell values into
   * triples.
   *
   * @param subjectTemplate the subject IRI template of a row, with {@code {column}} placeholders
   *     replaced by the row's cell values, e.g. {@code https://example.org/id/{col1}}
   * @param columns the column-to-predicate mappings; at least one
   */
  public record CsvMapping(String subjectTemplate, List<ColumnMapping> columns) {

    public CsvMapping {
      if (columns == null) {
        columns = List.of();
      }
    }
  }

  /**
   * One column-to-predicate mapping (feature 043, FR-DS-02): a non-empty cell of the column becomes
   * a literal triple with the configured predicate.
   *
   * @param column the name of the CSV column (the header record)
   * @param predicate the predicate IRI of the triple
   * @param datatype the optional datatype IRI of the literal; mutually exclusive with {@code
   *     language}
   * @param language the optional language tag of the literal; mutually exclusive with {@code
   *     datatype}
   */
  public record ColumnMapping(String column, String predicate, String datatype, String language) {}

  /**
   * The declarative mapping of a JSON file to Linked Data (feature 045, FR-DS-02): the rows pointer
   * selects the array that holds the records, the subject template renders the subject IRI of every
   * record, the pointer mappings turn value nodes into triples.
   *
   * @param rowsPointer the JSONPointer to the array holding the records, e.g. {@code /items}
   * @param subjectTemplate the subject IRI template of a record, with {@code {pointer}}
   *     placeholders replaced by the record's value at that JSONPointer, e.g. {@code
   *     https://example.org/id/{/id}}
   * @param mappings the pointer-to-predicate mappings; at least one
   */
  public record JsonMapping(
      String rowsPointer, String subjectTemplate, List<PointerMapping> mappings) {

    public JsonMapping {
      if (mappings == null) {
        mappings = List.of();
      }
    }
  }

  /**
   * One pointer-to-predicate mapping (feature 045, FR-DS-02): a present, non-empty value node at
   * the pointer becomes a literal triple with the configured predicate.
   *
   * @param pointer the JSONPointer to the value inside a record, e.g. {@code /name} or {@code
   *     /address/city}
   * @param predicate the predicate IRI of the triple
   * @param datatype the optional datatype IRI of the literal; mutually exclusive with {@code
   *     language}
   * @param language the optional language tag of the literal; mutually exclusive with {@code
   *     datatype}
   */
  public record PointerMapping(
      String pointer, String predicate, String datatype, String language) {}
}
