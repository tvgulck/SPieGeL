package be.vlaanderen.omgeving.spiegel.config;

/**
 * One declared sort field of a query collection's {@code filter-sort} group (FR-EP-06, feature 087,
 * ADR 0115): the query variable the {@code ORDER BY ?sort} placeholder substitutes to, and the
 * configured direction.
 *
 * @param variable the SPARQL variable name in the endpoint's configured query that the sort clause
 *     is built from, such as {@code date}; required and matched against a conservative
 *     variable-name pattern by the validator (AC-5.2)
 * @param direction the configured sort direction: {@code asc} (the default) or {@code desc}; a
 *     {@code _sort=-<name>} request reverses it
 * @param label the optional human-readable label of the sort field on the HTML filter/sort form
 *     (feature 098, ADR 0126): a single string, not multilingual; {@code null} or blank when the
 *     form falls back to the technical parameter name. Appended at the END of the record, per the
 *     insertion-position rule
 */
public record SortProperties(String variable, String direction, String label) {

  /** The default direction of a sort field. */
  public static final String DEFAULT_DIRECTION = "asc";

  public SortProperties {
    if (direction == null || direction.isBlank()) {
      direction = DEFAULT_DIRECTION;
    }
    if (label != null && label.isBlank()) {
      label = null;
    }
  }
}
