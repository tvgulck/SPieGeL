package be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration;

/**
 * One declared filter of a query collection's {@code filter-sort} group, as the web adapter needs
 * it (FR-EP-06, feature 087, ADR 0115). The bootstrap maps the YAML properties to this type; the
 * adapter does not depend on {@code spiegel-bootstrap}.
 *
 * @param variable the SPARQL variable name in the endpoint's configured query that the {@code
 *     _filter.<name>} value is bound to
 * @param datatype the datatype of the bound term: {@code string} (the default, a plain literal),
 *     {@code integer} or {@code date} (a typed literal) or {@code iri} (an IRI resource)
 */
public record FilterConfiguration(String variable, String datatype) {

  /** The default datatype of a filter: a plain string literal. */
  public static final String DEFAULT_DATATYPE = "string";

  public FilterConfiguration {
    if (datatype == null || datatype.isBlank()) {
      datatype = DEFAULT_DATATYPE;
    }
  }
}
