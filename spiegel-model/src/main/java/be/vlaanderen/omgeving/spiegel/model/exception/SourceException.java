package be.vlaanderen.omgeving.spiegel.model.exception;

/**
 * Thrown when a data source answers with an error, refuses a query, or sends a result that cannot
 * be parsed. The web adapter answers this with {@code 502} problem type {@code source-error}; the
 * data source's own message is never copied into the response (FR-4, AC-4.2).
 */
public class SourceException extends RuntimeException {

  public SourceException(String message, Throwable cause) {
    super(message, cause);
  }
}
