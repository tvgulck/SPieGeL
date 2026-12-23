package be.vlaanderen.omgeving.spiegel.adapter.out.json.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of the on-disk subject index of the streaming strategy (feature 079, ADR 0107): the build
 * and lookup round trip, the file-order of the answers, the lifecycle of the index file (build,
 * adopt, delete) and the handling of stale and corrupt leftovers of an unclean stop.
 */
class OnDiskSubjectIndexTest {

  private static final String CONFIG_KEY = "/items\nhttps://example.org/id/{/code}";
  private static final String BE = "https://example.org/id/BE";
  private static final String NL = "https://example.org/id/NL";
  private static final String XX = "https://example.org/id/XX";

  @FunctionalInterface
  private interface ThrowingRunnable {
    void run() throws Exception;
  }

  private static Path sourceFile(Path dir) throws IOException {
    Path json = dir.resolve("source.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\"},{\"code\":\"NL\"}]}");
    return json;
  }

  private static String sourceKey(Path source) {
    return source.toAbsolutePath().normalize().toString();
  }

  private static String setIndexDirectory(Path indexDir) {
    String previous = System.getProperty(OnDiskSubjectIndex.INDEX_DIR_PROPERTY);
    System.setProperty(OnDiskSubjectIndex.INDEX_DIR_PROPERTY, indexDir.toString());
    return previous;
  }

  private static void restoreIndexDirectory(String previous) {
    if (previous == null) {
      System.clearProperty(OnDiskSubjectIndex.INDEX_DIR_PROPERTY);
    } else {
      System.setProperty(OnDiskSubjectIndex.INDEX_DIR_PROPERTY, previous);
    }
  }

  /** Runs the runnable with the index directory system property pointed at the given directory. */
  private static void withIndexDirectory(Path indexDir, ThrowingRunnable runnable)
      throws Exception {
    String previous = setIndexDirectory(indexDir);
    try {
      runnable.run();
    } finally {
      restoreIndexDirectory(previous);
    }
  }

  /** Builds a finished index of the source in the given index directory and returns it. */
  private static OnDiskSubjectIndex buildIndex(Path indexDir, Path source) throws Exception {
    String previous = setIndexDirectory(indexDir);
    try {
      OnDiskSubjectIndex index = OnDiskSubjectIndex.open(source, sourceKey(source), CONFIG_KEY);
      index.put(BE, 10L);
      index.put(NL, 20L);
      index.put(BE, 30L);
      index.finish();
      return index;
    } finally {
      restoreIndexDirectory(previous);
    }
  }

  /**
   * Copies an index file into a fresh directory, where no live index of this JVM holds it: it plays
   * the leftover of an unclean stop.
   */
  private static Path copyAsLeftover(Path indexFile, Path dir) throws IOException {
    Files.createDirectories(dir);
    Path copy = dir.resolve(indexFile.getFileName().toString());
    Files.copy(indexFile, copy);
    return copy;
  }

  @Test
  void aBuiltIndexAnswersTheOffsetsInFileOrder(@TempDir Path dir) throws Exception {
    Path source = sourceFile(dir);
    Path indexDir = dir.resolve("indexes");
    withIndexDirectory(
        indexDir,
        () -> {
          try (OnDiskSubjectIndex index =
              OnDiskSubjectIndex.open(source, sourceKey(source), CONFIG_KEY)) {
            assertThat(index.reused()).isFalse();
            index.put(BE, 10L);
            index.put(NL, 20L);
            index.put(BE, 30L);
            index.finish();

            assertThat(index.offsetsFor(BE)).containsExactly(10L, 30L);
            assertThat(index.offsetsFor(NL)).containsExactly(20L);
            assertThat(index.offsetsFor(XX)).isEmpty();
            assertThat(Files.exists(index.path())).isTrue();
          }
          // Closing deleted the index file.
          try (Stream<Path> files = Files.list(indexDir)) {
            assertThat(files.toList()).isEmpty();
          }
        });
  }

  @Test
  void closeIsIdempotentAndAClosedIndexRefusesLookups(@TempDir Path dir) throws Exception {
    Path source = sourceFile(dir);
    withIndexDirectory(
        dir.resolve("indexes"),
        () -> {
          OnDiskSubjectIndex index = OnDiskSubjectIndex.open(source, sourceKey(source), CONFIG_KEY);
          index.put(BE, 10L);
          index.finish();
          Path path = index.path();

          index.close();
          index.close();

          assertThat(Files.exists(path)).isFalse();
          assertThatThrownBy(() -> index.offsetsFor(BE)).isInstanceOf(IllegalStateException.class);
        });
  }

  @Test
  void twoLiveIndexesShareOneFileSafely(@TempDir Path dir) throws Exception {
    Path source = sourceFile(dir);
    withIndexDirectory(
        dir.resolve("indexes"),
        () -> {
          OnDiskSubjectIndex first = OnDiskSubjectIndex.open(source, sourceKey(source), CONFIG_KEY);
          first.put(BE, 10L);
          first.finish();
          // The second index adopts the still-current file of the first instead of rebuilding.
          OnDiskSubjectIndex second =
              OnDiskSubjectIndex.open(source, sourceKey(source), CONFIG_KEY);
          assertThat(second.reused()).isTrue();
          assertThat(second.path()).isEqualTo(first.path());

          // Closing the first holder does not delete the file the second still reads.
          first.close();
          assertThat(Files.exists(second.path())).isTrue();
          assertThat(second.offsetsFor(BE)).containsExactly(10L);

          second.close();
          assertThat(Files.exists(second.path())).isFalse();
        });
  }

  @Test
  void aStillCurrentLeftoverIsAdopted(@TempDir Path dir) throws Exception {
    Path source = sourceFile(dir);
    Path second = dir.resolve("second");
    OnDiskSubjectIndex built = buildIndex(dir.resolve("first"), source);
    Path copy = copyAsLeftover(built.path(), second);
    built.close(); // the original is cleaned up; the copy plays the leftover of an unclean stop

    withIndexDirectory(
        second,
        () -> {
          try (OnDiskSubjectIndex index =
              OnDiskSubjectIndex.open(source, sourceKey(source), CONFIG_KEY)) {
            assertThat(index.reused()).isTrue();
            assertThat(index.path()).isEqualTo(copy);
            assertThat(index.offsetsFor(BE)).containsExactly(10L, 30L);
            assertThat(index.offsetsFor(NL)).containsExactly(20L);
            assertThat(index.offsetsFor(XX)).isEmpty();
          }
        });
    assertThat(Files.exists(copy)).isFalse();
  }

  @Test
  void aStaleLeftoverIsDeletedAndRebuilt(@TempDir Path dir) throws Exception {
    Path source = sourceFile(dir);
    Path second = dir.resolve("second");
    OnDiskSubjectIndex built = buildIndex(dir.resolve("first"), source);
    Path copy = copyAsLeftover(built.path(), second);
    built.close();

    // The source changed since the leftover was built: a new size and modification time.
    Files.writeString(
        source, "{\"items\":[{\"code\":\"BE\"},{\"code\":\"NL\"},{\"code\":\"FR\"}]}");
    Files.setLastModifiedTime(
        source, FileTime.fromMillis(Files.getLastModifiedTime(source).toMillis() + 10_000));

    withIndexDirectory(
        second,
        () -> {
          try (OnDiskSubjectIndex index =
              OnDiskSubjectIndex.open(source, sourceKey(source), CONFIG_KEY)) {
            assertThat(index.reused()).isFalse();
            assertThat(index.path()).isNotEqualTo(copy);
            index.put("https://example.org/id/FR", 40L);
            index.finish();
            assertThat(index.offsetsFor("https://example.org/id/FR")).containsExactly(40L);
            assertThat(index.offsetsFor(BE)).isEmpty();
          }
        });
    assertThat(Files.exists(copy)).isFalse();
  }

  @Test
  void aCorruptLeftoverIsDeletedAndRebuilt(@TempDir Path dir) throws Exception {
    Path source = sourceFile(dir);
    Path second = dir.resolve("second");
    OnDiskSubjectIndex built = buildIndex(dir.resolve("first"), source);
    Path copy = copyAsLeftover(built.path(), second);
    built.close();
    Files.write(copy, new byte[] {1, 2, 3, 4, 5}); // garbage: no valid header

    withIndexDirectory(
        second,
        () -> {
          try (OnDiskSubjectIndex index =
              OnDiskSubjectIndex.open(source, sourceKey(source), CONFIG_KEY)) {
            assertThat(index.reused()).isFalse();
            assertThat(index.path()).isNotEqualTo(copy);
            index.put(BE, 10L);
            index.finish();
            assertThat(index.offsetsFor(BE)).containsExactly(10L);
          }
        });
    assertThat(Files.exists(copy)).isFalse();
  }

  @Test
  void aTruncatedLeftoverIsDeletedAndRebuilt(@TempDir Path dir) throws Exception {
    Path source = sourceFile(dir);
    Path second = dir.resolve("second");
    OnDiskSubjectIndex built = buildIndex(dir.resolve("first"), source);
    Path copy = copyAsLeftover(built.path(), second);
    built.close();
    try (FileChannel channel = FileChannel.open(copy, StandardOpenOption.WRITE)) {
      channel.truncate(channel.size() / 2);
    }

    withIndexDirectory(
        second,
        () -> {
          try (OnDiskSubjectIndex index =
              OnDiskSubjectIndex.open(source, sourceKey(source), CONFIG_KEY)) {
            assertThat(index.reused()).isFalse();
            assertThat(index.path()).isNotEqualTo(copy);
            index.put(BE, 10L);
            index.finish();
            assertThat(index.offsetsFor(BE)).containsExactly(10L);
          }
        });
    assertThat(Files.exists(copy)).isFalse();
  }

  @Test
  void theIndexDirectoryResolvesFromThePropertyThenTheDefault(@TempDir Path dir) throws Exception {
    Assumptions.assumeTrue(System.getProperty(OnDiskSubjectIndex.INDEX_DIR_PROPERTY) == null);
    Path expected =
        Path.of(System.getProperty("java.io.tmpdir"), OnDiskSubjectIndex.DEFAULT_INDEX_DIR_NAME)
            .toAbsolutePath()
            .normalize();
    assertThat(OnDiskSubjectIndex.indexDirectory()).isEqualTo(expected);

    Path custom = dir.resolve("custom");
    withIndexDirectory(
        custom,
        () ->
            assertThat(OnDiskSubjectIndex.indexDirectory())
                .isEqualTo(custom.toAbsolutePath().normalize()));
  }

  @Test
  void anIndexDirectoryThatIsAFileFailsFast(@TempDir Path dir) throws Exception {
    Path source = sourceFile(dir);
    Path notADirectory = dir.resolve("not-a-directory");
    Files.writeString(notADirectory, "x");

    withIndexDirectory(
        notADirectory,
        () ->
            assertThatThrownBy(() -> OnDiskSubjectIndex.open(source, sourceKey(source), CONFIG_KEY))
                .isInstanceOf(SourceException.class));
  }

  @Test
  void aHalfBuiltIndexNeverValidatesAsCurrent(@TempDir Path dir) throws Exception {
    // An unclean stop in the middle of a build leaves a placeholder header with a zero magic; the
    // next boot must delete it and rebuild instead of adopting a half-written index.
    Path source = sourceFile(dir);
    Path second = dir.resolve("second");
    Path first = dir.resolve("first");
    String previous = setIndexDirectory(first);
    Path halfBuilt;
    try {
      OnDiskSubjectIndex index = OnDiskSubjectIndex.open(source, sourceKey(source), CONFIG_KEY);
      index.put(BE, 10L); // put, but never finish: the header still carries the zero magic
      halfBuilt = index.path();
      Path copy = copyAsLeftover(halfBuilt, second);
      index.close();
      withIndexDirectory(
          second,
          () -> {
            try (OnDiskSubjectIndex reopened =
                OnDiskSubjectIndex.open(source, sourceKey(source), CONFIG_KEY)) {
              assertThat(reopened.reused()).isFalse();
              assertThat(reopened.path()).isNotEqualTo(copy);
            }
          });
      assertThat(Files.exists(copy)).isFalse();
    } finally {
      restoreIndexDirectory(previous);
    }
  }
}
