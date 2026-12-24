package be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration;

/**
 * One declared sort field of a query collection's {@code filter-sort} group, as the web adapter
 * needs it (FR-EP-06, feature 087, ADR 0115). The bootstrap maps the YAML properties to this type;
 * the adapter does not depend on {@code spiegel-bootstrap}.
 *
 * @param variable the SPARQL variable name in the endpoint's configured query that the sort clause
 *     substituted into the {@code ORDER BY ?sort} placeholder is built from
 * @param direction the configured sort direction: {@code asc} (the default) or {@code desc}; a
 *     {@code _sort=-<name>} request reverses it
 * @param label the optional human-readable label of the sort field on the HTML filter/sort form
 *     (feature 098, ADR 0126): a single string, not multilingual; {@code null} when the form falls
 *     back to the technical parameter name. Appended at the END of the record, per the
 *     insertion-position rule
 */
public record SortConfiguration(String variable, String direction, String label) {

  /** The default direction of a sort field. */
  public static final String DEFAULT_DIRECTION = "asc";

  public SortConfiguration {
    if (direction == null || direction.isBlank()) {
      direction = DEFAULT_DIRECTION;
    }
    if (label != null && label.isBlank()) {
      label = null;
    }
  }
}
