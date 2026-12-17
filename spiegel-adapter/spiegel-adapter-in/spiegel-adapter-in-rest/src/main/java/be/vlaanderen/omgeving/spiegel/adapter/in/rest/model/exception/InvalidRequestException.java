package be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception;

/**
 * A request that cannot be honoured as sent, such as a suffix and a {@code _format} that disagree
 * (AC-3.13) or an {@code Accept} header that cannot be parsed (AC-3.17). Answered as a {@code 400}
 * problem with type {@code invalid-request} (FR-4).
 */
public class InvalidRequestException extends RuntimeException {

  public InvalidRequestException(String message) {
    super(message);
  }
}
