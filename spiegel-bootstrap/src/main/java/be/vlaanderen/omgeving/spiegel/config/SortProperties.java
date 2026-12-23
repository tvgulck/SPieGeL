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
 */
public record SortProperties(String variable, String direction) {

  /** The default direction of a sort field. */
  public static final String DEFAULT_DIRECTION = "asc";

  public SortProperties {
    if (direction == null || direction.isBlank()) {
      direction = DEFAULT_DIRECTION;
    }
  }
}
