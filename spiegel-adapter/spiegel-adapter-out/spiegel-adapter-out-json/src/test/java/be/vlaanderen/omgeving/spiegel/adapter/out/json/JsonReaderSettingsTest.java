package be.vlaanderen.omgeving.spiegel.adapter.out.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** Tests of the module-local reader settings of the JSON source (feature 066, ADR 0094). */
class JsonReaderSettingsTest {

  @Test
  void theDocumentedDefaultThresholdIsTenMebibytes() {
    assertThat(JsonReaderSettings.DEFAULT_STREAM_THRESHOLD_BYTES).isEqualTo(10L * 1024 * 1024);
    assertThat(JsonReaderSettings.defaults().streamThresholdBytes())
        .isEqualTo(JsonReaderSettings.DEFAULT_STREAM_THRESHOLD_BYTES);
  }

  @Test
  void resolveFallsBackToTheDefaultWhenNothingIsSet() {
    Assumptions.assumeTrue(System.getProperty(JsonReaderSettings.THRESHOLD_PROPERTY) == null);
    Assumptions.assumeTrue(System.getenv(JsonReaderSettings.THRESHOLD_ENV) == null);

    assertThat(JsonReaderSettings.resolve().streamThresholdBytes())
        .isEqualTo(JsonReaderSettings.DEFAULT_STREAM_THRESHOLD_BYTES);
  }

  @Test
  void resolveHonoursTheSystemProperty() {
    withProperty(
        "1024",
        () -> assertThat(JsonReaderSettings.resolve().streamThresholdBytes()).isEqualTo(1024L));
  }

  @Test
  void resolveRefusesAValueThatIsNotANumberOfBytes() {
    withProperty(
        "abc",
        () -> assertThatThrownBy(JsonReaderSettings::resolve).isInstanceOf(SourceException.class));
  }

  @Test
  void resolveRefusesANegativeValue() {
    withProperty(
        "-1",
        () -> assertThatThrownBy(JsonReaderSettings::resolve).isInstanceOf(SourceException.class));
  }

  @Test
  void aNegativeThresholdIsRefused() {
    assertThatThrownBy(() -> new JsonReaderSettings(-1)).isInstanceOf(SourceException.class);
  }

  @Test
  void aZeroThresholdStreamsEveryFileBasedSource() {
    assertThat(new JsonReaderSettings(0).streamThresholdBytes()).isZero();
  }

  @Test
  void orResolveKeepsExplicitSettingsAndResolvesNull() {
    JsonReaderSettings explicit = new JsonReaderSettings(42);
    assertThat(JsonReaderSettings.orResolve(explicit)).isSameAs(explicit);
    assertThat(JsonReaderSettings.orResolve(null).streamThresholdBytes())
        .isEqualTo(JsonReaderSettings.resolve().streamThresholdBytes());
  }

  /** Sets the threshold system property for the duration of the runnable, then restores it. */
  private static void withProperty(String value, Runnable runnable) {
    String previous = System.getProperty(JsonReaderSettings.THRESHOLD_PROPERTY);
    try {
      System.setProperty(JsonReaderSettings.THRESHOLD_PROPERTY, value);
      runnable.run();
    } finally {
      if (previous == null) {
        System.clearProperty(JsonReaderSettings.THRESHOLD_PROPERTY);
      } else {
        System.setProperty(JsonReaderSettings.THRESHOLD_PROPERTY, previous);
      }
    }
  }
}
