package be.vlaanderen.omgeving.spiegel.model.exception;

/**
 * Thrown when a value carried by the request cannot be bound into the query template: the
 * parameterized substitution of the SPARQL endpoint adapter refuses the term (Jena's injection
 * guard, for example a {@code >} in a client path segment that is bound as an IRI), so the query is
 * never parsed or run. The request cannot be honoured as sent, so the web adapter answers this with
 * {@code 400} problem type {@code invalid-request} (FR-4) — a client error, not a failure of the
 * data source. The refused value and the query text stay out of the response (AC-4.9).
 *
 * <p>This is deliberately a different type from {@link SourceException}: a source failure is a
 * server-side {@code 502}, whereas an unbindable request value is a client-side {@code 400}. The
 * translation happens at the binding step of the repository, before parsing, so a malformed
 * server-side query template (a parse failure) is never mistaken for a client error.
 */
public class InvalidQueryBindingException extends RuntimeException {

  public InvalidQueryBindingException(String message, Throwable cause) {
    super(message, cause);
  }
}
