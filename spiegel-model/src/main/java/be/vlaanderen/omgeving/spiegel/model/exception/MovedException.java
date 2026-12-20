package be.vlaanderen.omgeving.spiegel.model.exception;

/**
 * Thrown when the described resource has a recorded move (FR-URI-08/11): a triple {@code <resource>
 * dct:isReplacedBy <new>} or {@code owl:sameAs <new>}. The web adapter answers {@code 301 Moved
 * Permanently} with the new URI as {@code Location}.
 */
public class MovedException extends RuntimeException {

  private final String newUri;

  public MovedException(String newUri) {
    super("The resource has moved to " + newUri);
    this.newUri = newUri;
  }

  /** The URI the resource moved to. */
  public String newUri() {
    return newUri;
  }
}
