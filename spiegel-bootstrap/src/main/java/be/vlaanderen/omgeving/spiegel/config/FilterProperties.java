package be.vlaanderen.omgeving.spiegel.config;

/**
 * One declared filter of a query collection's {@code filter-sort} group (FR-EP-06, feature 087, ADR
 * 0115): the query variable the {@code _filter.<name>} value binds to, and the datatype of the RDF
 * term it binds as.
 *
 * @param variable the SPARQL variable name in the endpoint's configured query that the filter value
 *     is bound to, such as {@code year}; required and matched against a conservative variable-name
 *     pattern by the validator (AC-5.2)
 * @param datatype the datatype of the bound term: {@code string} (the default, a plain literal),
 *     {@code integer} or {@code date} (a typed literal) or {@code iri} (an IRI resource, prefixed
 *     names expanded with the tenant's prefix map)
 * @param label the optional human-readable label of the filter input on the HTML filter/sort form
 *     (feature 098, ADR 0126): a single string, not multilingual; {@code null} or blank when the
 *     form falls back to the technical parameter name. Appended at the END of the record, per the
 *     insertion-position rule
 */
public record FilterProperties(String variable, String datatype, String label) {

  /** The default datatype of a filter: a plain string literal. */
  public static final String DEFAULT_DATATYPE = "string";

  public FilterProperties {
    if (datatype == null || datatype.isBlank()) {
      datatype = DEFAULT_DATATYPE;
    }
    if (label != null && label.isBlank()) {
      label = null;
    }
  }
}
