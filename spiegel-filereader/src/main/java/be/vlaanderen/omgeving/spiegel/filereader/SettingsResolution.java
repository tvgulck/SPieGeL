package be.vlaanderen.omgeving.spiegel.filereader;

/**
 * The settings-resolution chain (feature 086, ADR 0114): a setting resolves from the system
 * property, then the environment variable, then — when neither is set — the adapter applies its
 * documented default. The chain was duplicated in the JSON module ({@code JsonReaderSettings} and
 * {@code OnDiskSubjectIndex}) before the extraction.
 *
 * <p>Which settings resolve this way at all remains the adapter's documented policy: the JSON
 * adapter resolves its stream threshold and index directory from the property, the environment and
 * a default (ADR 0094, ADR 0107); the CSV adapter deliberately keeps its threshold a module-local
 * constant plus a constructor overload, so directly-constructed repositories behave like
 * bootstrap-wired ones (ADR 0103, difference 5).
 */
public final class SettingsResolution {

  private SettingsResolution() {}

  /**
   * Resolves a setting: the system property, then the environment variable, then {@code null} when
   * neither holds a non-blank value. The caller applies its default and parses the value.
   *
   * @param propertyName the system property name
   * @param envName the environment variable name
   * @return the first non-blank value, or {@code null} when neither is set
   */
  public static String resolve(String propertyName, String envName) {
    String value = System.getProperty(propertyName);
    if (value == null || value.isBlank()) {
      value = System.getenv(envName);
    }
    if (value == null || value.isBlank()) {
      return null;
    }
    return value;
  }
}
