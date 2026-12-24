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
 * @param searchEnabled whether the endpoint offers keyword search through {@code _search} (feature
 *     098, ADR 0126): {@code false} by default, and only when {@code true} is a present, non-blank
 *     {@code _search} parameter parsed at all. Appended at the END of the record, per the
 *     insertion-position rule
 */
public record FilterSortConfiguration(
    Map<String, FilterConfiguration> filters,
    Map<String, SortConfiguration> sorts,
    String defaultSort,
    boolean searchEnabled) {

  public FilterSortConfiguration {
    if (filters == null) {
      filters = Map.of();
    }
    if (sorts == null) {
      sorts = Map.of();
    }
  }

  /**
   * Whether the group declares no capability at all: no filter, no sort field and no keyword search
   * (feature 098 — a group carrying only {@code search-enabled} is not empty).
   */
  public boolean isEmpty() {
    return filters.isEmpty() && sorts.isEmpty() && !searchEnabled;
  }
}
