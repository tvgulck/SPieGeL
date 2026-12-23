package be.vlaanderen.omgeving.spiegel.adapter.out.json;

import be.vlaanderen.omgeving.spiegel.filereader.SettingsResolution;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;

/**
 * The module-local reader settings of the JSON source (feature 066, ADR 0094).
 *
 * <p>The settings are module-local because the shared bootstrap configuration records must not
 * change for this feature: central integration can later expose {@code stream-threshold-bytes} as a
 * YAML property and pass it through {@code ApplicationConfig} to the repository constructor that
 * accepts these settings. Until then the settings resolve from the system property {@value
 * #THRESHOLD_PROPERTY}, then from the environment variable {@value #THRESHOLD_ENV}, then from the
 * documented default, so operations can tune the threshold without a redeploy of the bootstrap.
 *
 * @param streamThresholdBytes the size in bytes above which a file-based source is streamed instead
 *     of read into memory; {@code 0} streams every file-based source; a {@code classpath:} location
 *     has no seekable file and is always read into memory
 */
public record JsonReaderSettings(long streamThresholdBytes) {

  /** The documented default threshold: 10 MiB. */
  public static final long DEFAULT_STREAM_THRESHOLD_BYTES = 10L * 1024L * 1024L;

  /** The system property that overrides the threshold. */
  public static final String THRESHOLD_PROPERTY = "spiegel.json.stream-threshold-bytes";

  /** The environment variable that overrides the threshold when the system property is absent. */
  public static final String THRESHOLD_ENV = "SPIEGEL_JSON_STREAM_THRESHOLD_BYTES";

  public JsonReaderSettings {
    if (streamThresholdBytes < 0) {
      throw new SourceException(
          "The JSON stream threshold must not be negative: " + streamThresholdBytes + ".", null);
    }
  }

  /** The settings with the documented default threshold. */
  public static JsonReaderSettings defaults() {
    return new JsonReaderSettings(DEFAULT_STREAM_THRESHOLD_BYTES);
  }

  /**
   * Resolves the settings: the system property {@value #THRESHOLD_PROPERTY}, then the environment
   * variable {@value #THRESHOLD_ENV}, then the documented default. A value that is not a number of
   * bytes fails fast as a {@link SourceException}, like every other misconfiguration of a source.
   * The property-then-environment chain is the shared {@link SettingsResolution} (feature 086, ADR
   * 0114); the property names, the default and the parsing are this adapter's policy.
   */
  public static JsonReaderSettings resolve() {
    String value = SettingsResolution.resolve(THRESHOLD_PROPERTY, THRESHOLD_ENV);
    if (value == null) {
      return defaults();
    }
    try {
      return new JsonReaderSettings(Long.parseLong(value.trim()));
    } catch (NumberFormatException e) {
      throw new SourceException(
          "The JSON stream threshold '" + value + "' is not a number of bytes.", e);
    }
  }

  /** The given settings, or the resolved ones when {@code null}. */
  public static JsonReaderSettings orResolve(JsonReaderSettings settings) {
    return settings != null ? settings : resolve();
  }
}
