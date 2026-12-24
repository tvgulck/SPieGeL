package be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception;

/**
 * A rejected list parameter of a query collection's paged list — an unknown or repeated {@code
 * _filter.<name>} or {@code _sort}, a value that fails its datatype's lexical check, a list
 * parameter on an endpoint that configures none, or a {@code _search} keyword on an endpoint
 * without an explicitly enabled search (feature 098, ADR 0126, amending ADR 0115).
 *
 * <p>The type is an {@link InvalidRequestException}, so the machine contract of feature 087 is
 * unchanged: {@code ContentNegotiationProblemHandler} answers it with the same {@code 400} problem
 * of type {@code invalid-request} (FR-4) and the same technical detail as before. The subtype
 * carries a {@link Reason}, so that same advice can answer an HTML-preferring client with a
 * friendly, page-language error page instead of the raw technical detail — the settled product
 * decision for the filter/sort form. The reason names no client value: the friendly texts are
 * deliberately generic, and the technical detail with the names stays in the problem+json answer
 * for machines.
 */
public class InvalidListParameterException extends InvalidRequestException {

  /** Why the list parameter was refused; selects the friendly interface text for HTML clients. */
  public enum Reason {
    /** An unknown {@code _filter.<name>} on an endpoint that configures filters. */
    UNKNOWN_FILTER,
    /** An unknown {@code _sort} name on an endpoint that configures sorts. */
    UNKNOWN_SORT,
    /** A repeated {@code _filter.<name>} parameter. */
    REPEATED_FILTER,
    /** A repeated {@code _sort} parameter (feature 098, decision 1). */
    REPEATED_SORT,
    /** A filter value that fails its datatype's lexical check. */
    INVALID_FILTER_VALUE,
    /** A {@code _filter.*} or {@code _sort} parameter on an endpoint without the group. */
    NOT_CONFIGURED,
    /** A {@code _search} keyword on an endpoint without an enabled search (feature 098). */
    SEARCH_NOT_ENABLED,
    /** An unknown prefix in an {@code iri} filter value. */
    UNKNOWN_PREFIX
  }

  private final Reason reason;

  public InvalidListParameterException(Reason reason, String message) {
    super(message);
    this.reason = reason;
  }

  /** The reason the parameter was refused. */
  public Reason reason() {
    return reason;
  }
}
