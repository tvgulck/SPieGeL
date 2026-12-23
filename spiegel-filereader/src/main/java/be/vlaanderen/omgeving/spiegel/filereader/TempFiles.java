package be.vlaanderen.omgeving.spiegel.filereader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Temporary-file hygiene for the file readers (feature 086, ADR 0114): every temporary file a
 * reader creates — the spool of a large {@code classpath:} resource, the on-disk subject index of
 * the JSON streaming strategy — is registered delete-on-exit as a safety net, and deleting one
 * quietly ignores a failure because that registration still applies. The {@code deleteQuietly}
 * helper was duplicated three times in the JSON module before the extraction.
 */
public final class TempFiles {

  private TempFiles() {}

  /**
   * Registers a temporary file for deletion when the JVM exits.
   *
   * @param path the temporary file
   */
  public static void deleteOnExit(Path path) {
    path.toFile().deleteOnExit();
  }

  /**
   * Deletes a temporary file, ignoring a failure — the file is registered delete-on-exit, so
   * nothing lasting leaks.
   *
   * @param path the temporary file
   */
  public static void deleteQuietly(Path path) {
    try {
      Files.deleteIfExists(path);
    } catch (IOException e) {
      // Ignored: delete-on-exit still applies.
    }
  }
}
