package be.vlaanderen.omgeving.spiegel.filereader;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Spools a {@code classpath:} resource to a temporary file when it exceeds a byte threshold, so a
 * streaming strategy has a seekable file to work on (feature 086, ADR 0114). This is the mechanism
 * {@code JsonTable.spool} introduced for feature 075 (ADR 0103) — the later phase ADR 0094 named —
 * extracted because it is format-agnostic: the decision holds at most the threshold of raw bytes in
 * memory, and a resource beyond it is copied whole to a temporary file registered delete-on-exit.
 *
 * <p>Whether an adapter spools at all is a documented per-format policy, not shared: the JSON
 * adapter spools and seeks in the spool (ADR 0103, difference 3), the CSV adapter deliberately
 * re-streams the resource per query and never touches the disk.
 */
public final class ClasspathSpool {

  private ClasspathSpool() {}

  /**
   * Spools a {@code classpath:} resource to a temporary file when it exceeds the threshold.
   *
   * <p>The resource is buffered while it may still be at or below the threshold — at most the
   * threshold of raw bytes in memory, the same bound an in-memory read works with. A resource that
   * ends within the threshold answers {@code null}: the in-memory read applies and no spool is left
   * behind. A resource beyond it is copied whole — the buffered head plus the rest — to a temporary
   * file registered delete-on-exit, which the caller deletes when done ({@link
   * TempFiles#deleteQuietly(Path)}).
   *
   * @param url a {@code classpath:} location
   * @param sourceKind the adapter's name in the error messages, e.g. {@code "JSON"}
   * @param classLoader the class loader the resource resolves against
   * @param thresholdBytes the stream threshold in bytes
   * @param tempPrefix the prefix of the temporary file name
   * @param tempSuffix the suffix of the temporary file name
   * @return the temporary file holding the whole resource, or {@code null} when the resource is at
   *     or below the threshold
   * @throws SourceException when the url is missing, is not a {@code classpath:} location, has an
   *     unsupported scheme, or names a missing or unreadable resource
   */
  public static Path spoolAboveThreshold(
      URI url,
      String sourceKind,
      ClassLoader classLoader,
      long thresholdBytes,
      String tempPrefix,
      String tempSuffix) {
    if (url == null) {
      throw new SourceException("The " + sourceKind + " data source has no url.", null);
    }
    try {
      if (SourceLocations.filePath(url, sourceKind) != null) {
        throw new SourceException(
            "A file-based " + sourceKind + " data source is already seekable and needs no spool.",
            null);
      }
    } catch (IOException e) {
      throw new SourceException("The " + sourceKind + " data source could not be read.", e);
    }
    try (InputStream in = SourceLocations.open(url, sourceKind, classLoader)) {
      ByteArrayOutputStream head = new ByteArrayOutputStream();
      byte[] chunk = new byte[8192];
      long total = 0;
      int read;
      // Buffer the resource while it may still be at or below the threshold.
      while (total <= thresholdBytes && (read = in.read(chunk)) != -1) {
        head.write(chunk, 0, read);
        total += read;
      }
      if (total <= thresholdBytes) {
        // The resource ended within the threshold: no spool, the in-memory read applies.
        return null;
      }
      // Above the threshold: spool what was buffered plus the rest to a temporary file.
      Path temp = Files.createTempFile(tempPrefix, tempSuffix);
      boolean keep = false;
      try (OutputStream out = Files.newOutputStream(temp)) {
        head.writeTo(out);
        while ((read = in.read(chunk)) != -1) {
          out.write(chunk, 0, read);
        }
        keep = true;
      } finally {
        if (!keep) {
          Files.deleteIfExists(temp);
        }
      }
      TempFiles.deleteOnExit(temp);
      return temp;
    } catch (IOException e) {
      throw new SourceException("The " + sourceKind + " data source could not be read.", e);
    }
  }
}
