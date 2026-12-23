package be.vlaanderen.omgeving.spiegel.filereader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of the shared reload policy (feature 086, ADR 0114): the negative-value refusal, the {@code
 * classpath:} refusal, the throttle and the modification check both mirror repositories duplicated,
 * with the adapter's name kept in the messages.
 */
class SourceReloadTest {

  @Test
  void aNullReloadSecondsDisablesThePolicy(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("source.csv");
    Files.writeString(file, "code\nBE\n");

    SourceReload reload = new SourceReload(file.toUri(), null, "CSV");

    assertThat(reload.isEnabled()).isFalse();
    assertThat(reload.isDue(System.nanoTime())).isFalse();
  }

  @Test
  void aNegativeReloadSecondsFailsFast() {
    assertThatThrownBy(() -> SourceReload.checkReloadSeconds(-1, "CSV"))
        .isInstanceOf(SourceException.class)
        .hasMessage("The CSV data source has a negative reload-seconds.");
    assertThatThrownBy(() -> SourceReload.checkReloadSeconds(-1, "JSON"))
        .isInstanceOf(SourceException.class)
        .hasMessage("The JSON data source has a negative reload-seconds.");
    assertThatThrownBy(() -> new SourceReload(URI.create("classpath:/x.csv"), -1, "CSV"))
        .isInstanceOf(SourceException.class)
        .hasMessage("The CSV data source has a negative reload-seconds.");
  }

  @Test
  void reloadOnAClasspathLocationFailsFast() {
    assertThatThrownBy(() -> new SourceReload(URI.create("classpath:/x.csv"), 1, "CSV"))
        .isInstanceOf(SourceException.class)
        .hasMessage("Reload is not supported for a classpath: CSV data source; use a file path.");
    assertThatThrownBy(() -> new SourceReload(URI.create("classpath:/x.json"), 1, "JSON"))
        .isInstanceOf(SourceException.class)
        .hasMessage("Reload is not supported for a classpath: JSON data source; use a file path.");
  }

  @Test
  void anUnsupportedSchemeFailsFast() {
    assertThatThrownBy(() -> new SourceReload(URI.create("https://example.org/x.csv"), 1, "CSV"))
        .isInstanceOf(SourceException.class)
        .hasMessage("The CSV data source has an unsupported url scheme.");
  }

  @Test
  void theInitialStatPinsTheBootModificationTime(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("source.csv");
    Files.writeString(file, "code\nBE\n");
    FileTime boot = Files.getLastModifiedTime(file);

    SourceReload reload = new SourceReload(file.toUri(), 0, "CSV");

    assertThat(reload.isEnabled()).isTrue();
    assertThat(reload.lastModified()).isEqualTo(boot);
    assertThat(reload.stat()).isEqualTo(boot);
    assertThat(reload.isUnmodified(boot)).isTrue();
  }

  @Test
  void aZeroIntervalStatsOnEveryCheck(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("source.csv");
    Files.writeString(file, "code\nBE\n");
    SourceReload reload = new SourceReload(file.toUri(), 0, "CSV");

    assertThat(reload.isDue(System.nanoTime())).isTrue();
  }

  @Test
  void theCheckIsThrottledUntilTheIntervalElapses(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("source.csv");
    Files.writeString(file, "code\nBE\n");
    SourceReload reload = new SourceReload(file.toUri(), 3600, "CSV");

    // The first check is only due an hour after boot.
    long now = System.nanoTime();
    assertThat(reload.isDue(now)).isFalse();
    // Once the interval has elapsed since the last check, the check is due.
    reload.markChecked(now - 3_600_000_000_000L);
    assertThat(reload.isDue(now)).isTrue();
    // A check starts the next interval.
    reload.markChecked(now);
    assertThat(reload.isDue(now)).isFalse();
  }

  @Test
  void aModifiedFileIsSeenAndRecorded(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("source.csv");
    Files.writeString(file, "code\nBE\n");
    FileTime boot = Files.getLastModifiedTime(file);
    SourceReload reload = new SourceReload(file.toUri(), 0, "CSV");

    Files.setLastModifiedTime(file, FileTime.fromMillis(boot.toMillis() + 10_000));
    FileTime modified = reload.stat();
    assertThat(reload.isUnmodified(modified)).isFalse();

    reload.updateLastModified(modified);
    assertThat(reload.lastModified()).isEqualTo(modified);
    assertThat(reload.isUnmodified(modified)).isTrue();
  }

  @Test
  void anUninspectableFileFailsLoudly(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("source.csv");
    Files.writeString(file, "code\nBE\n");
    SourceReload reload = new SourceReload(file.toUri(), 0, "CSV");
    Files.delete(file);

    assertThatThrownBy(reload::stat)
        .isInstanceOf(SourceException.class)
        .hasMessage("The CSV data source could not be inspected.");
  }
}
