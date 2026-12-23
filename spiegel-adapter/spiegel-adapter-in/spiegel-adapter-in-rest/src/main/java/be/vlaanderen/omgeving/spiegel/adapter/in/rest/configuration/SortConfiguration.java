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
 */
public record SortConfiguration(String variable, String direction) {

  /** The default direction of a sort field. */
  public static final String DEFAULT_DIRECTION = "asc";

  public SortConfiguration {
    if (direction == null || direction.isBlank()) {
      direction = DEFAULT_DIRECTION;
    }
  }
}
