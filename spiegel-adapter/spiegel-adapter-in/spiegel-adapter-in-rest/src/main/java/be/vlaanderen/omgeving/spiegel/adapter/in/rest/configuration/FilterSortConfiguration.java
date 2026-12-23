package be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration;

import java.util.Map;

/**
 * The optional {@code filter-sort} group of a query collection endpoint, as the web adapter needs
 * it (FR-EP-06, feature 087, ADR 0115): the filters and sort fields a client may use on the
 * endpoint's paged list, bound into the endpoint's configured query as variables. The bootstrap
 * maps the YAML properties to this type; the adapter does not depend on {@code spiegel-bootstrap}.
 *
 * @param filters the declared filters by parameter name
 * @param sorts the declared sort fields by parameter name
 * @param defaultSort the name of the configured sort that applies when the request carries no
 *     {@code _sort}; required when {@code sorts} is configured (the validator refuses the
 *     configuration otherwise)
 */
public record FilterSortConfiguration(
    Map<String, FilterConfiguration> filters,
    Map<String, SortConfiguration> sorts,
    String defaultSort) {

  public FilterSortConfiguration {
    if (filters == null) {
      filters = Map.of();
    }
    if (sorts == null) {
      sorts = Map.of();
    }
  }

  /** Whether the group declares any filter or sort field at all. */
  public boolean isEmpty() {
    return filters.isEmpty() && sorts.isEmpty();
  }
}
