package be.vlaanderen.omgeving.spiegel.filereader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of the shared source-location resolution (feature 086, ADR 0114): the scheme rules and
 * {@code classpath:} handling both mirror readers duplicated, with the adapter's name kept in the
 * refusal message.
 */
class SourceLocationsTest {

  private static final URI CLASSPATH = URI.create("classpath:/reader-sample.txt");

  @Test
  void aPlainPathResolvesAgainstTheFileSystem() throws IOException {
    assertThat(SourceLocations.filePath(URI.create("relative/path.csv"), "CSV"))
        .isEqualTo(Paths.get("relative/path.csv"));
  }

  @Test
  void aFileUrlResolvesAgainstTheFileSystem(@TempDir Path dir) throws IOException {
    URI url = dir.resolve("source.csv").toUri();

    assertThat(SourceLocations.filePath(url, "JSON")).isEqualTo(Paths.get(url));
  }

  @Test
  void aClasspathLocationHasNoFilePath() throws IOException {
    assertThat(SourceLocations.filePath(CLASSPATH, "CSV")).isNull();
  }

  @Test
  void anUnsupportedSchemeIsRefusedWithTheAdapterNameInTheMessage() {
    URI url = URI.create("https://example.org/source.csv");

    assertThatThrownBy(() -> SourceLocations.filePath(url, "CSV"))
        .isInstanceOf(IOException.class)
        .hasMessage("unsupported scheme for a CSV data source: https");
    assertThatThrownBy(() -> SourceLocations.filePath(url, "JSON"))
        .isInstanceOf(IOException.class)
        .hasMessage("unsupported scheme for a JSON data source: https");
  }

  @Test
  void openReadsAFileBasedLocation(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("source.csv");
    Files.writeString(file, "code,name\nBE,Belgie\n");

    try (InputStream in =
        SourceLocations.open(file.toUri(), "CSV", SourceLocationsTest.class.getClassLoader())) {
      assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8))
          .isEqualTo("code,name\nBE,Belgie\n");
    }
  }

  @Test
  void openReadsAClasspathResourceAgainstTheGivenClassLoader() throws IOException {
    byte[] expected;
    try (InputStream in =
        SourceLocationsTest.class.getClassLoader().getResourceAsStream("reader-sample.txt")) {
      expected = in.readAllBytes();
    }

    try (InputStream in =
        SourceLocations.open(CLASSPATH, "CSV", SourceLocationsTest.class.getClassLoader())) {
      assertThat(in.readAllBytes()).isEqualTo(expected);
    }
  }

  @Test
  void openRefusesAMissingClasspathResource() {
    assertThatThrownBy(
            () ->
                SourceLocations.open(
                    URI.create("classpath:/does-not-exist.txt"),
                    "CSV",
                    SourceLocationsTest.class.getClassLoader()))
        .isInstanceOf(IOException.class)
        .hasMessage("classpath resource not found: does-not-exist.txt");
  }

  @Test
  void openRefusesAnUnsupportedScheme() {
    assertThatThrownBy(
            () ->
                SourceLocations.open(
                    URI.create("https://example.org/source.csv"),
                    "JSON",
                    SourceLocationsTest.class.getClassLoader()))
        .isInstanceOf(IOException.class)
        .hasMessage("unsupported scheme for a JSON data source: https");
  }
}
