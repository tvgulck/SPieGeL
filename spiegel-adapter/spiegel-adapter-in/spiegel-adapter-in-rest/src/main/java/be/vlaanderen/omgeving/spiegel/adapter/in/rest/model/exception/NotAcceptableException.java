package be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception;

/**
 * No offered format can be served for the request: the client accepts none of them (AC-3.11), the
 * {@code _format} parameter names no offered format (AC-3.12), or the description cannot be written
 * in the explicitly requested RDF/XML (AC-3.14). Answered as a {@code 406} problem with type {@code
 * not-acceptable} (FR-4).
 */
public class NotAcceptableException extends RuntimeException {

  private final boolean acceptDependent;

  public NotAcceptableException(String message) {
    this(message, false);
  }

  /**
   * @param message the problem detail
   * @param acceptDependent whether the outcome depended on the {@code Accept} header, in which case
   *     the response carries {@code Vary: Accept} (FR-4)
   */
  public NotAcceptableException(String message, boolean acceptDependent) {
    super(message);
    this.acceptDependent = acceptDependent;
  }

  /** Whether the outcome depended on the {@code Accept} header. */
  public boolean isAcceptDependent() {
    return acceptDependent;
  }
}
