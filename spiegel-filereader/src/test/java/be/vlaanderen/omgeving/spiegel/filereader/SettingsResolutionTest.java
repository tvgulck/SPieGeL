package be.vlaanderen.omgeving.spiegel.filereader;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * Tests of the shared settings-resolution chain (feature 086, ADR 0114): the system property, then
 * the environment variable, then absent — the adapter applies its default.
 */
class SettingsResolutionTest {

  private static final String PROPERTY = "spiegel.test.setting";
  private static final String ENV = "SPIEGEL_TEST_SETTING";

  @Test
  void theSystemPropertyWins() {
    Assumptions.assumeTrue(System.getenv(ENV) == null);
    withProperty(
        "1024", () -> assertThat(SettingsResolution.resolve(PROPERTY, ENV)).isEqualTo("1024"));
  }

  @Test
  void aBlankPropertyFallsThrough() {
    Assumptions.assumeTrue(System.getenv(ENV) == null);
    withProperty("   ", () -> assertThat(SettingsResolution.resolve(PROPERTY, ENV)).isNull());
  }

  @Test
  void nothingSetResolvesToNull() {
    Assumptions.assumeTrue(System.getProperty(PROPERTY) == null);
    Assumptions.assumeTrue(System.getenv(ENV) == null);

    assertThat(SettingsResolution.resolve(PROPERTY, ENV)).isNull();
  }

  /** Sets the system property for the duration of the runnable, then restores it. */
  private static void withProperty(String value, Runnable runnable) {
    String previous = System.getProperty(PROPERTY);
    try {
      System.setProperty(PROPERTY, value);
      runnable.run();
    } finally {
      if (previous == null) {
        System.clearProperty(PROPERTY);
      } else {
        System.setProperty(PROPERTY, previous);
      }
    }
  }
}
