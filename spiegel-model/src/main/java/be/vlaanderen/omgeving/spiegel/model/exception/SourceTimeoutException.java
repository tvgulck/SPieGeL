package be.vlaanderen.omgeving.spiegel.model.exception;

/**
 * Thrown when a data source does not answer within the configured time-out. The web adapter answers
 * this with {@code 504} problem type {@code source-timeout} (FR-4, AC-4.3).
 */
public class SourceTimeoutException extends RuntimeException {

  public SourceTimeoutException(String message, Throwable cause) {
    super(message, cause);
  }
}
