package be.vlaanderen.omgeving.spiegel.filereader;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

/**
 * The reload policy of a file source (feature 086, ADR 0114): the modification check both mirror
 * repositories duplicated — the negative-{@code reloadSeconds} refusal, the resolution of the file
 * to stat (refusing a {@code classpath:} location, ADR 0077), the stat itself, and the throttle
 * that stats at most once every {@code reloadSeconds} seconds ({@code 0} stats on every query).
 *
 * <p>The object holds the check state — the last modification time seen and the last check
 * timestamp — so a repository keeps one collaborator instead of four duplicated fields. What a
 * reload does when the check fires remains the adapter's policy: the CSV repository re-reads and
 * re-indexes through its row threshold, the JSON repository re-builds its store under a write lock
 * and re-evaluates its byte threshold (ADR 0103). Both keep the converged rule: a reload
 * re-evaluates the threshold while the source is in memory, and a streaming source stays streaming
 * until reboot.
 *
 * <p><strong>Construction order matters for the error contract.</strong> {@link
 * #checkReloadSeconds(Integer, String)} runs early in a repository constructor, where both adapters
 * refused a negative value before the load; the constructor itself runs late, where both resolved
 * the reload path and took the initial stat after the load. Keeping the two moments keeps the order
 * in which coexisting faults are reported byte-for-byte identical.
 */
public final class SourceReload {

  private final String sourceKind;
  private final long intervalNanos;
  private final Path path;

  private volatile FileTime lastModified;
  private volatile long lastCheckNanos;

  /**
   * Refuses a negative {@code reloadSeconds}, failing the boot as a {@link SourceException} like
   * every other misconfiguration of a source. Called early in a repository constructor, before the
   * load, where both adapters performed the check.
   *
   * @param reloadSeconds the configured reload interval; {@code null} disables reload
   * @param sourceKind the adapter's name in the message, e.g. {@code "CSV"}
   */
  public static void checkReloadSeconds(Integer reloadSeconds, String sourceKind) {
    if (reloadSeconds != null && reloadSeconds < 0) {
      throw new SourceException(
          "The " + sourceKind + " data source has a negative reload-seconds.", null);
    }
  }

  /**
   * Resolves the reload policy of a location: the file to stat, the initial modification time and
   * the start of the first check interval. Called late in a repository constructor, after the load,
   * where both adapters resolved the reload path.
   *
   * @param url the location of the data source
   * @param reloadSeconds the minimum number of seconds between modification checks; {@code 0}
   *     checks on every query; {@code null} disables reload
   * @param sourceKind the adapter's name in the messages, e.g. {@code "CSV"}
   * @throws SourceException when {@code reloadSeconds} is negative, the location is a {@code
   *     classpath:} location (reload requires a file to stat), the scheme is unsupported, or the
   *     file cannot be inspected
   */
  public SourceReload(URI url, Integer reloadSeconds, String sourceKind) {
    checkReloadSeconds(reloadSeconds, sourceKind);
    this.sourceKind = sourceKind;
    if (reloadSeconds == null) {
      this.intervalNanos = 0;
      this.path = null;
      this.lastModified = null;
    } else {
      this.intervalNanos = reloadSeconds * 1_000_000_000L;
      this.path = resolvePath(url, sourceKind);
      this.lastModified = stat(this.path, sourceKind);
    }
    this.lastCheckNanos = System.nanoTime();
  }

  /** The file to stat for the reload check; refuses a {@code classpath:} location (feature 050). */
  private static Path resolvePath(URI url, String sourceKind) {
    try {
      Path path = SourceLocations.filePath(url, sourceKind);
      if (path == null) {
        throw new SourceException(
            "Reload is not supported for a classpath: "
                + sourceKind
                + " data source; use a file path.",
            null);
      }
      return path;
    } catch (IOException e) {
      throw new SourceException(
          "The " + sourceKind + " data source has an unsupported url scheme.", e);
    }
  }

  private static FileTime stat(Path path, String sourceKind) {
    try {
      return Files.getLastModifiedTime(path);
    } catch (IOException e) {
      throw new SourceException("The " + sourceKind + " data source could not be inspected.", e);
    }
  }

  /** Whether reload is configured; when not, every check is skipped. */
  public boolean isEnabled() {
    return path != null;
  }

  /**
   * Whether a modification check is due at the given time: the interval since the last check has
   * elapsed. A disabled policy is never due.
   */
  public boolean isDue(long nowNanos) {
    return isEnabled() && nowNanos - lastCheckNanos >= intervalNanos;
  }

  /** Records that a check ran at the given time, starting the next interval. */
  public void markChecked(long nowNanos) {
    this.lastCheckNanos = nowNanos;
  }

  /**
   * The current modification time of the reload file.
   *
   * @throws SourceException when the file cannot be inspected
   */
  public FileTime stat() {
    return stat(path, sourceKind);
  }

  /** The modification time the current store was built from. */
  public FileTime lastModified() {
    return lastModified;
  }

  /** Whether the given modification time equals the one the current store was built from. */
  public boolean isUnmodified(FileTime modified) {
    return modified.equals(lastModified);
  }

  /** Records the modification time a reloaded store was built from. */
  public void updateLastModified(FileTime modified) {
    this.lastModified = modified;
  }
}
