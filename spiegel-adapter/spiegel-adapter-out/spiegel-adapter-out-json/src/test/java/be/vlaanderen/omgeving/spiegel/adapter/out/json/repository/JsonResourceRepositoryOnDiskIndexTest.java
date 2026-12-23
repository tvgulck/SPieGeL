package be.vlaanderen.omgeving.spiegel.adapter.out.json.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.out.json.JsonReaderSettings;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.RDF;
import org.apache.commons.rdf.api.Triple;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of the on-disk subject index of the JSON source (feature 079, ADR 0107) through the
 * unchanged wiring signatures: a large generated file answers identically through the disk index,
 * small files keep the in-memory strategy and create no index, and the index lifecycle — built at
 * boot, reused across queries, invalidated on reload, deleted on close, adopted or rebuilt after a
 * restart — holds end to end.
 */
class JsonResourceRepositoryOnDiskIndexTest {

  private static final String ROWS = "/items";
  private static final String TEMPLATE = "https://example.org/id/{/code}";
  private static final String NS = "https://example.org/ns/";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String XSD_INTEGER = "http://www.w3.org/2001/XMLSchema#integer";

  private static final List<JsonPointerMapping> MAPPINGS =
      List.of(
          new JsonPointerMapping("/code", NS + "code", null, null, false),
          new JsonPointerMapping("/name", RDFS_LABEL, null, "nl", false),
          new JsonPointerMapping("/population", NS + "population", XSD_INTEGER, null, false));

  private static final JsonReaderSettings STREAM = new JsonReaderSettings(0);
  private static final JsonReaderSettings IN_MEMORY = new JsonReaderSettings(Long.MAX_VALUE);

  private final RDF rdf = new SimpleRDF();
  private final UserContext user = UserContext.of("test", Set.of());
  private final Profile profile = new Profile("default");

  @FunctionalInterface
  private interface ThrowingRunnable {
    void run() throws Exception;
  }

  private static SpResource resource(String localid) {
    return new SpResource("https://example.org", "/id", localid, "document", Map.of(), null);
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

  /** Builds a streaming repository of the file in the given index directory and returns it. */
  private static JsonResourceRepository buildIn(Path indexDir, Path json) throws Exception {
    String previous = setIndexDirectory(indexDir);
    try {
      return new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, MAPPINGS, null, STREAM);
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

  private static List<Path> indexFiles(Path indexDir) throws IOException {
    if (!Files.exists(indexDir)) {
      return List.of();
    }
    try (Stream<Path> files = Files.list(indexDir)) {
      return files.filter(p -> p.getFileName().toString().endsWith(".index")).toList();
    }
  }

  /** A generated JSON file larger than the documented default threshold, with its record count. */
  private record LargeFile(Path path, int records) {}

  private static LargeFile generateLargeFile(Path dir) throws IOException {
    StringBuilder content = new StringBuilder("{\"items\":[");
    int count = 0;
    while (content.length() < JsonReaderSettings.DEFAULT_STREAM_THRESHOLD_BYTES + 4096) {
      if (count > 0) {
        content.append(',');
      }
      content
          .append("{\"code\":\"C")
          .append(count)
          .append("\",\"name\":\"Country number ")
          .append(count)
          .append(" of the large extract\",\"population\":")
          .append(count)
          .append('}');
      count++;
    }
    content.append("]}");
    Path json = dir.resolve("large.json");
    Files.writeString(json, content.toString());
    return new LargeFile(json, count);
  }

  /** Both strategies answer the same graph: same size, and every triple of one is in the other. */
  private static void assertSameDescription(Optional<Graph> one, Optional<Graph> other) {
    assertThat(one.isPresent()).isEqualTo(other.isPresent());
    if (one.isEmpty()) {
      return;
    }
    assertThat(one.get().size()).isEqualTo(other.get().size());
    for (Triple triple : one.get().stream().toList()) {
      assertThat(
              other.get().contains(triple.getSubject(), triple.getPredicate(), triple.getObject()))
          .isTrue();
    }
    for (Triple triple : other.get().stream().toList()) {
      assertThat(one.get().contains(triple.getSubject(), triple.getPredicate(), triple.getObject()))
          .isTrue();
    }
  }

  @Test
  void aLargeGeneratedFileAnswersIdenticallyThroughTheDiskIndex(@TempDir Path dir)
      throws Exception {
    Path indexDir = dir.resolve("indexes");
    LargeFile large = generateLargeFile(dir);
    assertThat(Files.size(large.path()))
        .isGreaterThan(JsonReaderSettings.DEFAULT_STREAM_THRESHOLD_BYTES);

    withIndexDirectory(
        indexDir,
        () -> {
          // The unchanged bootstrap wiring signature resolves the default settings and streams.
          JsonResourceRepository disk =
              new JsonResourceRepository(large.path().toUri(), ROWS, TEMPLATE, MAPPINGS);
          JsonResourceRepository inMemory =
              new JsonResourceRepository(
                  large.path().toUri(), ROWS, TEMPLATE, MAPPINGS, null, IN_MEMORY);
          try {
            assertThat(disk.isStreaming()).isTrue();
            assertThat(inMemory.isStreaming()).isFalse();
            assertThat(disk.indexPath()).isNotNull();
            assertThat(Files.exists(disk.indexPath())).isTrue();
            assertThat(inMemory.indexPath()).isNull();
            // Exactly one index file: the in-memory strategy created none.
            assertThat(indexFiles(indexDir)).hasSize(1);

            for (String id : List.of("C0", "C42", "C" + (large.records() - 1), "UNKNOWN")) {
              assertSameDescription(
                  disk.findByResource(user, resource(id), profile),
                  inMemory.findByResource(user, resource(id), profile));
            }
          } finally {
            disk.close();
            inMemory.close();
          }
        });
    // Cleanup on close: no index file is left behind.
    assertThat(indexFiles(indexDir)).isEmpty();
  }

  @Test
  void aSmallFileKeepsTheInMemoryStrategyAndCreatesNoIndex(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("small.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"}]}");
    Path indexDir = dir.resolve("indexes");

    withIndexDirectory(
        indexDir,
        () -> {
          JsonResourceRepository repository =
              new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, MAPPINGS);
          try {
            assertThat(repository.isStreaming()).isFalse();
            assertThat(repository.indexPath()).isNull();
            assertThat(repository.findByResource(user, resource("BE"), profile)).isPresent();
            // The index directory is not even created for an in-memory source.
            assertThat(Files.exists(indexDir)).isFalse();
          } finally {
            repository.close();
          }
        });
  }

  @Test
  void queriesReuseTheIndexWithoutRebuilding(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("reuse.json");
    Files.writeString(
        json,
        "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"},{\"code\":\"NL\",\"name\":\"Nederland\"}]}");
    Path indexDir = dir.resolve("indexes");

    withIndexDirectory(
        indexDir,
        () -> {
          JsonResourceRepository repository =
              new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, MAPPINGS, 0, STREAM);
          try {
            Path index = repository.indexPath();
            FileTime built = Files.getLastModifiedTime(index);

            for (String id : List.of("BE", "NL", "XX", "BE")) {
              repository.findByResource(user, resource(id), profile);
            }

            // Every query ran the reload check; the unmodified file left the index untouched.
            assertThat(repository.indexPath()).isEqualTo(index);
            assertThat(Files.getLastModifiedTime(index)).isEqualTo(built);
            assertThat(indexFiles(indexDir)).hasSize(1);
          } finally {
            repository.close();
          }
        });
  }

  @Test
  void aReloadInvalidatesAndRebuildsTheIndex(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("reload.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"}]}");
    FileTime original = Files.getLastModifiedTime(json);
    Path indexDir = dir.resolve("indexes");

    withIndexDirectory(
        indexDir,
        () -> {
          JsonResourceRepository repository =
              new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, MAPPINGS, 0, STREAM);
          try {
            Path first = repository.indexPath();
            assertThat(repository.findByResource(user, resource("BE"), profile)).isPresent();

            Files.writeString(
                json,
                "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgium\"},{\"code\":\"NL\",\"name\":\"Nederland\"}]}");
            Files.setLastModifiedTime(json, FileTime.fromMillis(original.toMillis() + 10_000));

            Optional<Graph> after = repository.findByResource(user, resource("BE"), profile);
            assertThat(after).isPresent();
            assertThat(
                    after
                        .get()
                        .contains(
                            rdf.createIRI("https://example.org/id/BE"),
                            rdf.createIRI(RDFS_LABEL),
                            rdf.createLiteral("Belgium", "nl")))
                .isTrue();
            assertThat(repository.findByResource(user, resource("NL"), profile)).isPresent();

            // The modified source invalidated the old index: a new file was built and the old one
            // deleted.
            Path second = repository.indexPath();
            assertThat(second).isNotEqualTo(first);
            assertThat(Files.exists(first)).isFalse();
            assertThat(Files.exists(second)).isTrue();
            assertThat(indexFiles(indexDir)).hasSize(1);
          } finally {
            repository.close();
          }
        });
    assertThat(indexFiles(indexDir)).isEmpty();
  }

  @Test
  void closeDeletesTheIndexAndRefusesQueries(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("close.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"}]}");
    Path indexDir = dir.resolve("indexes");

    withIndexDirectory(
        indexDir,
        () -> {
          JsonResourceRepository repository =
              new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, MAPPINGS, null, STREAM);
          Path index = repository.indexPath();
          assertThat(Files.exists(index)).isTrue();

          repository.close();
          assertThat(Files.exists(index)).isFalse();
          repository.close(); // idempotent

          assertThatThrownBy(() -> repository.findByResource(user, resource("BE"), profile))
              .isInstanceOf(IllegalStateException.class);
        });
    assertThat(indexFiles(indexDir)).isEmpty();
  }

  @Test
  void aLeftoverIndexIsReusedAfterARestart(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("restart.json");
    Files.writeString(
        json,
        "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"},{\"code\":\"NL\",\"name\":\"Nederland\"}]}");
    Path second = dir.resolve("second");

    // A previous run built this index and stopped without cleaning up; its index file survives.
    JsonResourceRepository crashed = buildIn(dir.resolve("first"), json);
    Path copy = copyAsLeftover(crashed.indexPath(), second);
    crashed.close();

    withIndexDirectory(
        second,
        () -> {
          JsonResourceRepository restarted =
              new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, MAPPINGS, null, STREAM);
          JsonResourceRepository inMemory =
              new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, MAPPINGS, null, IN_MEMORY);
          try {
            // The leftover was adopted, not rebuilt: the same file, and identical answers.
            assertThat(restarted.indexPath()).isEqualTo(copy);
            for (String id : List.of("BE", "NL", "XX")) {
              assertSameDescription(
                  restarted.findByResource(user, resource(id), profile),
                  inMemory.findByResource(user, resource(id), profile));
            }
          } finally {
            restarted.close();
            inMemory.close();
          }
        });
    assertThat(Files.exists(copy)).isFalse();
  }

  @Test
  void aStaleLeftoverIsRebuiltAfterARestart(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("stale.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"}]}");
    FileTime original = Files.getLastModifiedTime(json);
    Path second = dir.resolve("second");

    JsonResourceRepository crashed = buildIn(dir.resolve("first"), json);
    Path copy = copyAsLeftover(crashed.indexPath(), second);
    crashed.close();

    // The source changed since the leftover was built.
    Files.writeString(
        json,
        "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgium\"},{\"code\":\"NL\",\"name\":\"Nederland\"}]}");
    Files.setLastModifiedTime(json, FileTime.fromMillis(original.toMillis() + 10_000));

    withIndexDirectory(
        second,
        () -> {
          JsonResourceRepository restarted =
              new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, MAPPINGS, null, STREAM);
          try {
            assertThat(restarted.indexPath()).isNotEqualTo(copy);
            assertThat(Files.exists(copy)).isFalse(); // the stale leftover was deleted
            Optional<Graph> be = restarted.findByResource(user, resource("BE"), profile);
            assertThat(be).isPresent();
            assertThat(
                    be.get()
                        .contains(
                            rdf.createIRI("https://example.org/id/BE"),
                            rdf.createIRI(RDFS_LABEL),
                            rdf.createLiteral("Belgium", "nl")))
                .isTrue();
            assertThat(restarted.findByResource(user, resource("NL"), profile)).isPresent();
          } finally {
            restarted.close();
          }
        });
  }

  @Test
  void aCorruptLeftoverIsRebuiltAfterARestart(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("corrupt.json");
    Files.writeString(
        json,
        "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"},{\"code\":\"NL\",\"name\":\"Nederland\"}]}");
    Path second = dir.resolve("second");

    JsonResourceRepository crashed = buildIn(dir.resolve("first"), json);
    Path copy = copyAsLeftover(crashed.indexPath(), second);
    crashed.close();
    Files.write(copy, new byte[] {1, 2, 3, 4, 5}); // garbage: no valid header

    withIndexDirectory(
        second,
        () -> {
          JsonResourceRepository restarted =
              new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, MAPPINGS, null, STREAM);
          try {
            assertThat(restarted.indexPath()).isNotEqualTo(copy);
            assertThat(Files.exists(copy)).isFalse(); // the corrupt leftover was deleted
            assertThat(restarted.findByResource(user, resource("BE"), profile)).isPresent();
            assertThat(restarted.findByResource(user, resource("NL"), profile)).isPresent();
            assertThat(restarted.findByResource(user, resource("XX"), profile)).isEmpty();
          } finally {
            restarted.close();
          }
        });
  }

  @Test
  void repositoriesOfTheSameSourceShareTheIndexSafely(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("shared.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"}]}");
    Path indexDir = dir.resolve("indexes");

    withIndexDirectory(
        indexDir,
        () -> {
          JsonResourceRepository first =
              new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, MAPPINGS, null, STREAM);
          JsonResourceRepository second =
              new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, MAPPINGS, null, STREAM);
          try {
            // The second repository adopted the still-current index of the first.
            assertThat(second.indexPath()).isEqualTo(first.indexPath());

            // Closing the first holder does not delete the index the second still reads.
            first.close();
            assertThat(Files.exists(second.indexPath())).isTrue();
            assertThat(second.findByResource(user, resource("BE"), profile)).isPresent();
          } finally {
            second.close();
          }
        });
    assertThat(indexFiles(indexDir)).isEmpty();
  }

  @Test
  void closeDeletesTheClasspathSpoolAndItsIndex(@TempDir Path dir) throws Exception {
    Path indexDir = dir.resolve("indexes");

    withIndexDirectory(
        indexDir,
        () -> {
          JsonResourceRepository repository =
              new JsonResourceRepository(
                  URI.create("classpath:/countries.json"), ROWS, TEMPLATE, MAPPINGS, null, STREAM);
          Path spool = repository.sourcePath();
          Path index = repository.indexPath();
          assertThat(repository.isStreaming()).isTrue();
          assertThat(spool).isNotNull();
          assertThat(Files.exists(spool)).isTrue();
          assertThat(Files.exists(index)).isTrue();
          assertThat(repository.findByResource(user, resource("BE"), profile)).isPresent();

          repository.close();

          assertThat(Files.exists(spool)).isFalse();
          assertThat(Files.exists(index)).isFalse();
        });
    assertThat(indexFiles(indexDir)).isEmpty();
  }
}
