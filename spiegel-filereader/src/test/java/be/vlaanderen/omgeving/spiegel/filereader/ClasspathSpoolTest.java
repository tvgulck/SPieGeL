package be.vlaanderen.omgeving.spiegel.filereader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of the shared classpath spool (feature 086, ADR 0114): a resource above the byte threshold
 * is copied whole to a temporary file, a resource at or below it leaves no spool behind, and the
 * error contract keeps the adapter's name in the messages.
 */
class ClasspathSpoolTest {

  private static final URI CLASSPATH = URI.create("classpath:/reader-sample.txt");
  private static final ClassLoader LOADER = ClasspathSpoolTest.class.getClassLoader();

  private static byte[] resourceBytes() throws Exception {
    try (InputStream in = LOADER.getResourceAsStream("reader-sample.txt")) {
      return in.readAllBytes();
    }
  }

  private static Path spool(URI url, long thresholdBytes) {
    return ClasspathSpool.spoolAboveThreshold(
        url, "JSON", LOADER, thresholdBytes, "spiegel-test-spool-", ".txt");
  }

  @Test
  void aResourceAboveTheThresholdIsSpooledWhole() throws Exception {
    byte[] bytes = resourceBytes();
    Path spool = spool(CLASSPATH, bytes.length - 1);
    try {
      assertThat(spool).isNotNull();
      assertThat(Files.readAllBytes(spool)).isEqualTo(bytes);
    } finally {
      TempFiles.deleteQuietly(spool);
    }
  }

  @Test
  void aResourceAtOrBelowTheThresholdLeavesNoSpoolBehind() throws Exception {
    byte[] bytes = resourceBytes();

    // The boundary is inclusive: exactly the threshold still reads in memory.
    assertThat(spool(CLASSPATH, bytes.length)).isNull();
    assertThat(spool(CLASSPATH, bytes.length + 1)).isNull();
    assertThat(spool(CLASSPATH, Long.MAX_VALUE)).isNull();
  }

  @Test
  void aZeroThresholdSpoolsAnyNonEmptyResource() throws Exception {
    Path spool = spool(CLASSPATH, 0);
    try {
      assertThat(spool).isNotNull();
      assertThat(Files.readAllBytes(spool)).isEqualTo(resourceBytes());
    } finally {
      TempFiles.deleteQuietly(spool);
    }
  }

  @Test
  void aMissingResourceFailsFast() {
    assertThatThrownBy(() -> spool(URI.create("classpath:/does-not-exist.txt"), 0))
        .isInstanceOf(SourceException.class)
        .hasMessage("The JSON data source could not be read.");
  }

  @Test
  void aMissingUrlFailsFast() {
    assertThatThrownBy(() -> spool(null, 0))
        .isInstanceOf(SourceException.class)
        .hasMessage("The JSON data source has no url.");
  }

  @Test
  void aFileBasedLocationNeedsNoSpool(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("source.json");
    Files.writeString(file, "{}");

    assertThatThrownBy(() -> spool(file.toUri(), 0))
        .isInstanceOf(SourceException.class)
        .hasMessage("A file-based JSON data source is already seekable and needs no spool.");
  }

  @Test
  void anUnsupportedSchemeFailsFast() {
    assertThatThrownBy(() -> spool(URI.create("https://example.org/source.json"), 0))
        .isInstanceOf(SourceException.class)
        .hasMessage("The JSON data source could not be read.");
  }

  @Test
  void theAdapterNameStaysInTheMessages() {
    assertThatThrownBy(
            () ->
                ClasspathSpool.spoolAboveThreshold(
                    null, "CSV", LOADER, 0, "spiegel-test-spool-", ".txt"))
        .isInstanceOf(SourceException.class)
        .hasMessage("The CSV data source has no url.");
  }
}
