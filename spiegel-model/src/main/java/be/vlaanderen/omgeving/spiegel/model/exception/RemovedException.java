package be.vlaanderen.omgeving.spiegel.model.exception;

/**
 * Thrown when the described resource has a recorded removal (FR-URI-10/11): a triple {@code
 * <resource> <https://w3id.org/spiegel/ns/removed> "timestamp"}. The web adapter answers {@code 410
 * Gone} with a short tombstone — for a public caller only; a non-public caller gets the same {@code
 * 404} as a resource that does not exist, so its existence is not disclosed (FR-URI-06).
 */
public class RemovedException extends RuntimeException {

  /** The predicate of the triple that marks a resource as deliberately removed (FR-URI-10). */
  public static final String REMOVED_PREDICATE = "https://w3id.org/spiegel/ns/removed";

  private final String removedAt;

  public RemovedException(String removedAt) {
    super("The resource was removed" + (removedAt == null ? "" : " at " + removedAt));
    this.removedAt = removedAt;
  }

  /** The timestamp of the removal, from the tombstone triple, or {@code null}. */
  public String removedAt() {
    return removedAt;
  }
}
