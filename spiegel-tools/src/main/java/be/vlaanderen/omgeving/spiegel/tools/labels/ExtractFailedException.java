package be.vlaanderen.omgeving.spiegel.tools.labels;

/**
 * A failed label extraction (spec 094, AC-2.3/AC-2.4): the message names the failure for the
 * refresh report, and the previous extract at the output path is left untouched.
 */
public class ExtractFailedException extends Exception {

  public ExtractFailedException(String message) {
    super(message);
  }

  public ExtractFailedException(String message, Throwable cause) {
    super(message, cause);
  }
}
