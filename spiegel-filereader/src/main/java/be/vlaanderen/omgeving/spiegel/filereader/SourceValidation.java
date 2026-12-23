package be.vlaanderen.omgeving.spiegel.filereader;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.net.URI;
import java.net.URISyntaxException;

/**
 * The shared error contract of the file sources (feature 086, ADR 0114): the fail-fast validation
 * both mirror repositories duplicated verbatim. A misconfiguration stops the boot as a {@link
 * SourceException} instead of failing every request later.
 */
public final class SourceValidation {

  private SourceValidation() {}

  /**
   * Fails fast on a predicate or datatype IRI in a mapping configuration that is not a valid
   * absolute IRI (feature 050): a typo stops the boot instead of failing every request later. A
   * {@code null} or blank value is absent, not invalid, and passes.
   *
   * @param value the configured IRI
   * @param what what the value configures, named in the message, e.g. {@code "A CSV column mapping
   *     predicate"}
   * @throws SourceException when the value is not a valid or not an absolute IRI
   */
  public static void checkIri(String value, String what) {
    if (value == null || value.isBlank()) {
      return;
    }
    URI uri;
    try {
      uri = new URI(value);
    } catch (URISyntaxException e) {
      throw new SourceException(what + " '" + value + "' is not a valid IRI.", e);
    }
    if (!uri.isAbsolute()) {
      throw new SourceException(what + " '" + value + "' is not an absolute IRI.", null);
    }
  }
}
