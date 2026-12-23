package be.vlaanderen.omgeving.spiegel.filereader;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * The resolution of a source location: which file a location names, and how its bytes are opened
 * (feature 086, ADR 0114). This is the scheme resolution both mirror file readers duplicated
 * verbatim in {@code CsvTable.open}/{@code CsvTable.filePath} and {@code JsonTable.open}/{@code
 * JsonTable.filePath} (ADR 0077): a plain path or a {@code file:} URL resolves against the file
 * system, a {@code classpath:} URL against the class loader, and any other scheme is refused.
 *
 * <p>The {@code sourceKind} parameter ("CSV", "JSON") keeps the adapter's name in the refusal
 * message, so the error contract each adapter documented stays byte-for-byte identical. The {@code
 * classLoader} parameter keeps the resolution against the calling adapter's own class loader,
 * exactly as the duplicated code resolved against its own class.
 */
public final class SourceLocations {

  private SourceLocations() {}

  /**
   * The file system path of a file-based location — a plain path or a {@code file:} URL — or {@code
   * null} for a {@code classpath:} location, which has no file to stat (feature 050). Any other
   * scheme is refused.
   *
   * @param url the location of the data source
   * @param sourceKind the adapter's name in the refusal message, e.g. {@code "CSV"}
   * @return the path to read and stat, or {@code null} for a {@code classpath:} location
   * @throws IOException when the scheme is unsupported
   */
  public static Path filePath(URI url, String sourceKind) throws IOException {
    if (url.getScheme() == null) {
      return Paths.get(url.getPath());
    }
    if ("file".equals(url.getScheme())) {
      return Paths.get(url);
    }
    if ("classpath".equals(url.getScheme())) {
      return null;
    }
    throw new IOException(
        "unsupported scheme for a " + sourceKind + " data source: " + url.getScheme());
  }

  /**
   * Opens the bytes behind the location; see {@link #filePath(URI, String)} for the supported
   * schemes. A {@code classpath:} resource is resolved against the given class loader.
   *
   * @param url the location of the data source
   * @param sourceKind the adapter's name in the refusal message, e.g. {@code "CSV"}
   * @param classLoader the class loader a {@code classpath:} resource resolves against
   * @return the open stream; the caller closes it
   * @throws IOException when the scheme is unsupported or the file or resource is missing
   */
  public static InputStream open(URI url, String sourceKind, ClassLoader classLoader)
      throws IOException {
    Path path = filePath(url, sourceKind);
    if (path != null) {
      return Files.newInputStream(path);
    }
    String part = url.getSchemeSpecificPart();
    String resource = part.startsWith("/") ? part.substring(1) : part;
    InputStream in = classLoader.getResourceAsStream(resource);
    if (in == null) {
      throw new IOException("classpath resource not found: " + resource);
    }
    return in;
  }
}
