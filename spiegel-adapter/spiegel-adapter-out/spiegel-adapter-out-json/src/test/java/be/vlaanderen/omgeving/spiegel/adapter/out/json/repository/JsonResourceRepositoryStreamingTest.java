package be.vlaanderen.omgeving.spiegel.adapter.out.json.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.out.json.JsonReaderSettings;
import be.vlaanderen.omgeving.spiegel.adapter.out.json.JsonTable;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.RDF;
import org.apache.commons.rdf.api.Triple;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of the streaming strategy of the JSON source (feature 066, ADR 0094): a large generated
 * file is streamed instead of held in memory, small files keep the in-memory behaviour, and both
 * strategies answer the same triples and fail fast on the same misconfiguration.
 */
class JsonResourceRepositoryStreamingTest {

  private static final String ROWS = "/items";
  private static final String TEMPLATE = "https://example.org/id/{/code}";
  private static final String NS = "https://example.org/ns/";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String XSD_INTEGER = "http://www.w3.org/2001/XMLSchema#integer";

  private static final List<JsonPointerMapping> MAPPINGS =
      List.of(
          new JsonPointerMapping("/code", NS + "code", null, null, false),
          new JsonPointerMapping("/name", RDFS_LABEL, null, "nl", false),
          new JsonPointerMapping("/population", NS + "population", XSD_INTEGER, null, false),
          new JsonPointerMapping("/note", NS + "note", null, null, false),
          new JsonPointerMapping("/capital/name", NS + "capital", null, null, false));

  private static final JsonReaderSettings STREAM = new JsonReaderSettings(0);
  private static final JsonReaderSettings IN_MEMORY = new JsonReaderSettings(Long.MAX_VALUE);

  private final RDF rdf = new SimpleRDF();
  private final UserContext user = UserContext.of("test", Set.of());
  private final Profile profile = new Profile("default");

  private static SpResource resource(String localid) {
    return new SpResource("https://example.org", "/id", localid, "document", Map.of(), null);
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
          .append(",\"note\":\"Note ")
          .append(count)
          .append("\",\"capital\":{\"name\":\"Capital ")
          .append(count)
          .append("\"}}");
      count++;
    }
    content.append("]}");
    Path json = dir.resolve("large.json");
    Files.writeString(json, content.toString());
    return new LargeFile(json, count);
  }

  /**
   * FR-DS-02 (declarative JSON file-mapping clause): a large JSON file is published through its
   * pointer mappings while streaming; mapped triples and the empty result for an unknown id remain
   * intact.
   */
  @Test
  void aLargeGeneratedFileIsStreamedWithTheDefaultSettings(@TempDir Path dir) throws Exception {
    LargeFile large = generateLargeFile(dir);
    assertThat(Files.size(large.path()))
        .isGreaterThan(JsonReaderSettings.DEFAULT_STREAM_THRESHOLD_BYTES);

    // The health-probe signature of feature 045 streams the large file too, on the default
    // settings.
    JsonTable table = JsonTable.load(large.path().toUri(), ROWS);
    assertThat(table.isStreaming()).isTrue();
    assertThat(table.rowOffsets()).hasSize(large.records());

    // The existing wiring signature (features 045/050) picks the streaming strategy by itself.
    JsonResourceRepository repository =
        new JsonResourceRepository(large.path().toUri(), ROWS, TEMPLATE, MAPPINGS);
    assertThat(repository.isStreaming()).isTrue();

    Optional<Graph> description = repository.findByResource(user, resource("C42"), profile);
    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/C42");
    assertThat(graph.contains(subject, rdf.createIRI(NS + "code"), rdf.createLiteral("C42")))
        .isTrue();
    assertThat(
            graph.contains(
                subject,
                rdf.createIRI(RDFS_LABEL),
                rdf.createLiteral("Country number 42 of the large extract", "nl")))
        .isTrue();
    assertThat(
            graph.contains(
                subject,
                rdf.createIRI(NS + "population"),
                rdf.createLiteral("42", rdf.createIRI(XSD_INTEGER))))
        .isTrue();
    assertThat(graph.contains(subject, rdf.createIRI(NS + "note"), rdf.createLiteral("Note 42")))
        .isTrue();
    assertThat(
            graph.contains(subject, rdf.createIRI(NS + "capital"), rdf.createLiteral("Capital 42")))
        .isTrue();
    assertThat(graph.size()).isEqualTo(5);

    // An unknown id still answers not found, and the last record is reachable too.
    assertThat(repository.findByResource(user, resource("UNKNOWN"), profile)).isEmpty();
    assertThat(repository.findByResource(user, resource("C" + (large.records() - 1)), profile))
        .isPresent();
  }

  @Test
  void aSmallFileKeepsTheInMemoryStrategy(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("small.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"}]}");

    JsonResourceRepository repository =
        new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, MAPPINGS);

    assertThat(repository.isStreaming()).isFalse();
    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);
    assertThat(description).isPresent();
    assertThat(
            description
                .get()
                .contains(
                    rdf.createIRI("https://example.org/id/BE"),
                    rdf.createIRI(RDFS_LABEL),
                    rdf.createLiteral("Belgie", "nl")))
        .isTrue();
  }

  @Test
  void streamingAndInMemoryAnswerTheSameTriples(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("same.json");
    Files.writeString(
        json,
        "{\"items\":["
            + "{\"code\":\"BE\",\"name\":\"Belgie\",\"population\":11700000,\"note\":\"\","
            + "\"capital\":{\"name\":\"Brussel\"}},"
            + "{\"code\":\"NL\",\"name\":\"Nederland\",\"population\":18000000,"
            + "\"note\":\"Low lands\",\"capital\":{\"name\":\"Amsterdam\"}},"
            + "{\"code\":\"FR\",\"name\":\"Frankrijk\",\"population\":68000000,"
            + "\"capital\":{\"name\":\"Parijs\"}}]}");
    JsonResourceRepository streaming =
        new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, MAPPINGS, null, STREAM);
    JsonResourceRepository inMemory =
        new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, MAPPINGS, null, IN_MEMORY);
    assertThat(streaming.isStreaming()).isTrue();
    assertThat(inMemory.isStreaming()).isFalse();

    for (String id : List.of("BE", "NL", "FR", "XX")) {
      assertSameDescription(
          streaming.findByResource(user, resource(id), profile),
          inMemory.findByResource(user, resource(id), profile));
    }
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
  void streamingMergesRecordsWithTheSameSubject(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("dup.json");
    Files.writeString(
        json,
        "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"},{\"code\":\"BE\",\"name\":\"Belgium\"}]}");
    JsonResourceRepository repository =
        new JsonResourceRepository(
            json.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new JsonPointerMapping("/name", RDFS_LABEL, null, null, false)),
            null,
            STREAM);

    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    assertThat(graph.contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Belgie")))
        .isTrue();
    assertThat(graph.contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Belgium")))
        .isTrue();
    assertThat(graph.size()).isEqualTo(2);
  }

  @Test
  void streamingAnIriPointerYieldsAResourceTriple(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("iri.json");
    Files.writeString(
        json, "{\"items\":[{\"code\":\"BE\",\"seeAlso\":\"https://example.org/countries/BE\"}]}");
    JsonResourceRepository repository =
        new JsonResourceRepository(
            json.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new JsonPointerMapping("/seeAlso", NS + "seeAlso", null, null, true)),
            null,
            STREAM);

    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);

    assertThat(description).isPresent();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    assertThat(
            description
                .get()
                .contains(
                    subject,
                    rdf.createIRI(NS + "seeAlso"),
                    rdf.createIRI("https://example.org/countries/BE")))
        .isTrue();
  }

  @Test
  void streamingReloadPicksUpAModifiedFile(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("reload.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"}]}");
    FileTime original = Files.getLastModifiedTime(json);
    JsonResourceRepository reloading =
        new JsonResourceRepository(
            json.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new JsonPointerMapping("/name", RDFS_LABEL, null, null, false)),
            0,
            STREAM);
    assertThat(reloading.isStreaming()).isTrue();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    IRI label = rdf.createIRI(RDFS_LABEL);
    assertThat(
            reloading
                .findByResource(user, resource("BE"), profile)
                .get()
                .contains(subject, label, rdf.createLiteral("Belgie")))
        .isTrue();

    Files.writeString(
        json,
        "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgium\"},{\"code\":\"NL\","
            + "\"name\":\"Nederland\"}]}");
    Files.setLastModifiedTime(json, FileTime.fromMillis(original.toMillis() + 10_000));

    Optional<Graph> after = reloading.findByResource(user, resource("BE"), profile);
    assertThat(after).isPresent();
    assertThat(after.get().contains(subject, label, rdf.createLiteral("Belgium"))).isTrue();
    assertThat(after.get().contains(subject, label, rdf.createLiteral("Belgie"))).isFalse();
    // The rebuilt index holds the new record too.
    assertThat(reloading.findByResource(user, resource("NL"), profile)).isPresent();
  }

  @Test
  void aReloadCanFlipAnInMemorySourceToStreaming(@TempDir Path dir) throws Exception {
    // Mirrors CsvLargeFileTest.aReloadCanFlipAnIndexedSourceToStreaming: the converged reload rule
    // of feature 075 (ADR 0103) — a reload re-evaluates the threshold while the source is in
    // memory; ADR 0094 kept the strategy fixed at boot.
    Path json = dir.resolve("growing.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"}]}");
    FileTime original = Files.getLastModifiedTime(json);
    JsonReaderSettings threshold = new JsonReaderSettings(64);
    assertThat(Files.size(json)).isLessThan(64);
    JsonResourceRepository repository =
        new JsonResourceRepository(
            json.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new JsonPointerMapping("/name", RDFS_LABEL, null, null, false)),
            0,
            threshold);
    assertThat(repository.isStreaming()).isFalse();

    // The file grows beyond the threshold: the reload flips the source to streaming.
    Files.writeString(
        json,
        "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgium\"},{\"code\":\"NL\",\"name\":\"Nederland\"},"
            + "{\"code\":\"FR\",\"name\":\"Frankrijk\"}]}");
    Files.setLastModifiedTime(json, FileTime.fromMillis(original.toMillis() + 10_000));
    assertThat(Files.size(json)).isGreaterThan(64);

    Optional<Graph> newRecord = repository.findByResource(user, resource("FR"), profile);
    assertThat(newRecord).isPresent();
    assertThat(repository.isStreaming()).isTrue();
    Optional<Graph> edited = repository.findByResource(user, resource("BE"), profile);
    assertThat(edited).isPresent();
    assertThat(
            edited
                .get()
                .contains(
                    rdf.createIRI("https://example.org/id/BE"),
                    rdf.createIRI(RDFS_LABEL),
                    rdf.createLiteral("Belgium")))
        .isTrue();
  }

  @Test
  void aFlippedSourceStaysStreamingWhenTheFileShrinksAgain(@TempDir Path dir) throws Exception {
    // Mirrors CsvLargeFileTest.aFlippedSourceStaysStreamingWhenTheFileShrinksAgain: the converged
    // rule of feature 075 (ADR 0103) — once streaming, a source stays streaming until reboot.
    Path json = dir.resolve("shrinking.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"}]}");
    FileTime original = Files.getLastModifiedTime(json);
    JsonResourceRepository repository =
        new JsonResourceRepository(
            json.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new JsonPointerMapping("/name", RDFS_LABEL, null, null, false)),
            0,
            new JsonReaderSettings(64));
    assertThat(repository.isStreaming()).isFalse();

    // Grow beyond the threshold: the reload flips the source to streaming.
    Files.writeString(
        json,
        "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgium\"},{\"code\":\"NL\",\"name\":\"Nederland\"},"
            + "{\"code\":\"FR\",\"name\":\"Frankrijk\"}]}");
    Files.setLastModifiedTime(json, FileTime.fromMillis(original.toMillis() + 10_000));
    assertThat(repository.findByResource(user, resource("FR"), profile)).isPresent();
    assertThat(repository.isStreaming()).isTrue();

    // Shrink below the threshold again: the mode never flips back, and the rebuilt offset index
    // serves the current file.
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"}]}");
    Files.setLastModifiedTime(json, FileTime.fromMillis(original.toMillis() + 20_000));

    assertThat(repository.isStreaming()).isTrue();
    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);
    assertThat(description).isPresent();
    assertThat(
            description
                .get()
                .contains(
                    rdf.createIRI("https://example.org/id/BE"),
                    rdf.createIRI(RDFS_LABEL),
                    rdf.createLiteral("Belgie")))
        .isTrue();
    assertThat(repository.findByResource(user, resource("NL"), profile)).isEmpty();
  }

  @Test
  void anEditWithoutReloadFailsLoudly(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("edited.json");
    Files.writeString(
        json,
        "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"},{\"code\":\"NL\","
            + "\"name\":\"Nederland\"}]}");
    JsonResourceRepository repository =
        new JsonResourceRepository(
            json.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new JsonPointerMapping("/name", RDFS_LABEL, null, null, false)),
            null,
            STREAM);
    assertThat(repository.findByResource(user, resource("BE"), profile)).isPresent();

    // An edit that moves the records invalidates the offsets; without reload the query must fail
    // loudly instead of serving the wrong record's triples silently.
    Files.writeString(
        json,
        "{\"items\":[{\"code\":\"DE\",\"name\":\"Duitsland\"},{\"code\":\"BE\","
            + "\"name\":\"Belgie\"},{\"code\":\"NL\",\"name\":\"Nederland\"}]}");

    assertThatThrownBy(() -> repository.findByResource(user, resource("BE"), profile))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsFastOnAMissingFile(@TempDir Path dir) {
    assertThatThrownBy(
            () ->
                new JsonResourceRepository(
                    dir.resolve("missing.json").toUri(), ROWS, TEMPLATE, MAPPINGS, null, STREAM))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsFastOnAnInvalidRowsPointer(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("pointer.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\"}]}");

    assertThatThrownBy(
            () ->
                new JsonResourceRepository(json.toUri(), "items", TEMPLATE, MAPPINGS, null, STREAM))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsFastWhenTheRowsPointerDoesNotHoldAnArray(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("not-array.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\"}]}");

    assertThatThrownBy(
            () ->
                new JsonResourceRepository(
                    json.toUri(), "/items/0", TEMPLATE, MAPPINGS, null, STREAM))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsFastOnAMalformedFile(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("malformed.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\"}],\"tail\": }");

    assertThatThrownBy(
            () -> new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, MAPPINGS, null, STREAM))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsFastOnAMissingSubjectTemplate(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("template.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\"}]}");

    assertThatThrownBy(
            () -> new JsonResourceRepository(json.toUri(), ROWS, null, MAPPINGS, null, STREAM))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsFastWhenATemplatePlaceholderHoldsAContainer(@TempDir Path dir)
      throws Exception {
    Path json = dir.resolve("container.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\",\"capital\":{\"name\":\"Brussel\"}}]}");

    assertThatThrownBy(
            () ->
                new JsonResourceRepository(
                    json.toUri(),
                    ROWS,
                    "https://example.org/id/{/capital}",
                    MAPPINGS,
                    null,
                    STREAM))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsFastOnAnInvalidMappingPointer(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("mapping.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\"}]}");

    assertThatThrownBy(
            () ->
                new JsonResourceRepository(
                    json.toUri(),
                    ROWS,
                    TEMPLATE,
                    List.of(new JsonPointerMapping("name", RDFS_LABEL, null, null, false)),
                    null,
                    STREAM))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsFastOnAnInvalidPredicateIri(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("predicate.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\"}]}");

    assertThatThrownBy(
            () ->
                new JsonResourceRepository(
                    json.toUri(),
                    ROWS,
                    TEMPLATE,
                    List.of(new JsonPointerMapping("/code", "not a valid IRI", null, null, false)),
                    null,
                    STREAM))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsFastOnANegativeReloadSeconds(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("reload-negative.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\"}]}");

    assertThatThrownBy(
            () -> new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, MAPPINGS, -1, STREAM))
        .isInstanceOf(SourceException.class);
  }
}
