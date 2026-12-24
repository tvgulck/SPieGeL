package be.vlaanderen.omgeving.spiegel.config;

import java.util.Map;

/**
 * The optional {@code filter-sort} group of a query collection endpoint (FR-EP-06, feature 087, ADR
 * 0115): the filters and sort fields a client may use on the endpoint's paged list, bound into the
 * endpoint's configured query as variables. There are no shipped defaults — the tenant declares
 * exactly the fields its query supports. The group is valid only on a {@code collection} endpoint
 * with a non-blank {@code query}; the validator refuses it anywhere else (AC-5.1).
 *
 * @param filters the declared filters by parameter name: a {@code _filter.<name>=<value>} request
 *     parameter binds its value to the filter's configured query variable as the RDF term of its
 *     configured datatype
 * @param sorts the declared sort fields by parameter name: a {@code _sort=<name>} request parameter
 *     (or {@code _sort=-<name>} for the reversed direction) substitutes the query's {@code ORDER BY
 *     ?sort} placeholder with a clause built from the field's configured variable and direction
 * @param defaultSort the name of the configured sort that applies when the request carries no
 *     {@code _sort}; required when {@code sorts} is configured, so that an effective sort always
 *     exists for the {@code ?sort} placeholder
 * @param searchEnabled whether the endpoint offers keyword search through {@code _search} (feature
 *     098, ADR 0126): {@code false} by default, and only when {@code true} is a present, non-blank
 *     {@code _search} parameter parsed at all — on an endpoint without it the keyword answers 400.
 *     Appended at the END of the record, per the insertion-position rule
 */
public record FilterSortProperties(
    Map<String, FilterProperties> filters,
    Map<String, SortProperties> sorts,
    String defaultSort,
    boolean searchEnabled) {

  public FilterSortProperties {
    if (filters == null) {
      filters = Map.of();
    }
    if (sorts == null) {
      sorts = Map.of();
    }
  }
}
