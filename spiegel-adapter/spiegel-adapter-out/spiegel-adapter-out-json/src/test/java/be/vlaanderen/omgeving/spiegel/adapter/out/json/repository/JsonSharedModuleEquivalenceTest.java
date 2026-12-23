package be.vlaanderen.omgeving.spiegel.adapter.out.json.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.out.json.JsonReaderSettings;
import be.vlaanderen.omgeving.spiegel.adapter.out.json.JsonTable;
import be.vlaanderen.omgeving.spiegel.filereader.ClasspathSpool;
import be.vlaanderen.omgeving.spiegel.filereader.SettingsResolution;
import be.vlaanderen.omgeving.spiegel.filereader.SourceLocations;
import be.vlaanderen.omgeving.spiegel.filereader.SubjectTemplates;
import be.vlaanderen.omgeving.spiegel.filereader.TempFiles;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.Literal;
import org.apache.commons.rdf.api.RDF;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.api.Triple;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Equivalence tests of the JSON adapter against the shared {@code spiegel-filereader} module
 * (feature 086, ADR 0114): the extraction must not change any answer. The shared location
 * resolution, spool, rendering and settings chain are compared with the adapter's own API directly,
 * and the query answers are compared across the read paths the refactor touched — in-memory vs
 * streaming, and across the reload flip. The whole pre-existing suite stays green unchanged next to
 * these tests.
 */
class JsonSharedModuleEquivalenceTest {

  private static final URI COUNTRIES = URI.create("classpath:/countries.json");
  private static final String ROWS = "/items";
  private static final String TEMPLATE = "https://example.org/id/{/code}";
  private static final String NS = "https://example.org/ns/";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String XSD_INTEGER = "http://www.w3.org/2001/XMLSchema#integer";

  private static final JsonReaderSettings STREAM = new JsonReaderSettings(0);
  private static final JsonReaderSettings IN_MEMORY = new JsonReaderSettings(Long.MAX_VALUE);

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final RDF rdf = new SimpleRDF();
  private final UserContext user = UserContext.of("test", Set.of());
  private final Profile profile = new Profile("default");

  private static SpResource resource(String localid) {
    return new SpResource("https://example.org", "/id", localid, "document", Map.of(), null);
  }

  @Test
  void theSharedLocationResolutionMatchesTheTableApi(@TempDir Path dir) throws IOException {
    URI plain = URI.create("relative/path.json");
    assertThat(JsonTable.filePath(plain)).isEqualTo(SourceLocations.filePath(plain, "JSON"));

    URI file = dir.resolve("source.json").toUri();
    assertThat(JsonTable.filePath(file)).isEqualTo(SourceLocations.filePath(file, "JSON"));

    assertThat(JsonTable.filePath(COUNTRIES)).isNull();
    assertThat(SourceLocations.filePath(COUNTRIES, "JSON")).isNull();

    // An unsupported scheme is refused by both, with the same message.
    URI https = URI.create("https://example.org/source.json");
    assertThatThrownBy(() -> JsonTable.filePath(https))
        .isInstanceOf(IOException.class)
        .hasMessage("unsupported scheme for a JSON data source: https");
    assertThatThrownBy(() -> SourceLocations.filePath(https, "JSON"))
        .isInstanceOf(IOException.class)
        .hasMessage("unsupported scheme for a JSON data source: https");
  }

  @Test
  void theSharedSpoolMatchesTheResolvedSource() throws Exception {
    byte[] resource;
    try (InputStream in =
        JsonSharedModuleEquivalenceTest.class
            .getClassLoader()
            .getResourceAsStream("countries.json")) {
      resource = in.readAllBytes();
    }
    ClassLoader loader = JsonSharedModuleEquivalenceTest.class.getClassLoader();
    Path direct =
        ClasspathSpool.spoolAboveThreshold(
            COUNTRIES, "JSON", loader, 0, "spiegel-json-spool-", ".json");
    JsonTable.Source resolved = JsonTable.resolveSource(COUNTRIES, STREAM);
    try {
      assertThat(direct).isNotNull();
      assertThat(resolved.streaming()).isTrue();
      assertThat(resolved.spooled()).isTrue();
      // Both spools hold exactly the resource's bytes.
      assertThat(Files.readAllBytes(direct)).isEqualTo(resource);
      assertThat(Files.readAllBytes(resolved.path())).isEqualTo(resource);

      // At or below the threshold neither path leaves a spool behind.
      assertThat(
              ClasspathSpool.spoolAboveThreshold(
                  COUNTRIES, "JSON", loader, Long.MAX_VALUE, "spiegel-json-spool-", ".json"))
          .isNull();
      JsonTable.Source small = JsonTable.resolveSource(COUNTRIES, IN_MEMORY);
      assertThat(small.streaming()).isFalse();
      assertThat(small.spooled()).isFalse();
      assertThat(small.path()).isNull();
    } finally {
      TempFiles.deleteQuietly(direct);
      if (resolved.spooled()) {
        TempFiles.deleteQuietly(resolved.path());
      }
    }
  }

  @Test
  void theSharedRenderMatchesTheRepositoryRender() {
    // Regex-special characters: both render paths must agree and keep them literal.
    JsonNode row = MAPPER.readTree("{\"code\":\"a$b\\\\c\",\"name\":\"Belgie\"}");
    assertThat(JsonResourceRepository.render(TEMPLATE, row))
        .isEqualTo("https://example.org/id/a$b\\c")
        .isEqualTo(SubjectTemplates.render(TEMPLATE, pointer -> row.at(pointer).asText()));

    // A container value is still refused, with the same message.
    JsonNode container = MAPPER.readTree("{\"code\":{\"x\":1}}");
    assertThatThrownBy(() -> JsonResourceRepository.render(TEMPLATE, container))
        .isInstanceOf(SourceException.class)
        .hasMessage("The subject-template pointer {/code} holds an object or array, not a value.");
  }

  @Test
  void theSharedRenderKeepsSpecialCharactersLiteralThroughTheRepository(@TempDir Path dir)
      throws IOException {
    // $" is legal in an IRI but an illegal group reference in Matcher.appendReplacement: only the
    // quoted replacement of the shared skeleton renders it literally, on both read paths.
    Path json = dir.resolve("special.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"a$b\",\"name\":\"Belgie\"}]}");
    List<JsonPointerMapping> mappings =
        List.of(new JsonPointerMapping("/name", RDFS_LABEL, null, null, false));
    JsonResourceRepository inMemory =
        new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, mappings, null, IN_MEMORY);
    JsonResourceRepository streaming =
        new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, mappings, null, STREAM);
    try {
      assertThat(inMemory.isStreaming()).isFalse();
      assertThat(streaming.isStreaming()).isTrue();

      IRI subject = rdf.createIRI("https://example.org/id/a$b");
      for (JsonResourceRepository repository : List.of(inMemory, streaming)) {
        Optional<Graph> description = repository.findByResource(user, resource("a$b"), profile);
        assertThat(description).isPresent();
        assertThat(
                description
                    .get()
                    .contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Belgie")))
            .isTrue();
      }
    } finally {
      inMemory.close();
      streaming.close();
    }
  }

  @Test
  void aReloadFlipPreservesTheAnswers(@TempDir Path dir) throws IOException {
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
    try {
      assertThat(repository.isStreaming()).isFalse();
      Set<String> before =
          triples(repository.findByResource(user, resource("BE"), profile).orElseThrow());

      // The file grows beyond the threshold: the reload flips the source to streaming.
      Files.writeString(
          json,
          "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"},{\"code\":\"NL\",\"name\":\"Nederland\"},"
              + "{\"code\":\"FR\",\"name\":\"Frankrijk\"}]}");
      Files.setLastModifiedTime(json, FileTime.fromMillis(original.toMillis() + 10_000));
      assertThat(Files.size(json)).isGreaterThan(64);

      Optional<Graph> after = repository.findByResource(user, resource("BE"), profile);
      assertThat(repository.isStreaming()).isTrue();
      assertThat(after).isPresent();
      // The extraction did not change the answer: the streamed source answers what the index did.
      assertThat(triples(after.get())).containsExactlyInAnyOrderElementsOf(before);
    } finally {
      repository.close();
    }
  }

  @Test
  void streamedAndInMemoryAnswersRemainIdentical(@TempDir Path dir) throws IOException {
    Path json = dir.resolve("compare.json");
    Files.writeString(
        json,
        "{\"items\":["
            + "{\"code\":\"BE\",\"name\":\"Belgie\",\"population\":11700000,"
            + "\"seeAlso\":\"https://example.org/countries/BE\"},"
            + "{\"code\":\"BE\",\"name\":\"Belgium\",\"population\":11800000},"
            + "{\"code\":\"NL\",\"name\":\"Nederland\",\"note\":\"Low lands\","
            + "\"capital\":{\"name\":\"Amsterdam\"}}]}");
    List<JsonPointerMapping> mappings =
        List.of(
            new JsonPointerMapping("/code", NS + "code", null, null, false),
            new JsonPointerMapping("/name", RDFS_LABEL, null, "nl", false),
            new JsonPointerMapping("/population", NS + "population", XSD_INTEGER, null, false),
            new JsonPointerMapping("/note", NS + "note", null, null, false),
            new JsonPointerMapping("/seeAlso", NS + "seeAlso", null, null, true),
            new JsonPointerMapping("/capital/name", NS + "capital", null, null, false));
    JsonResourceRepository inMemory =
        new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, mappings, null, IN_MEMORY);
    JsonResourceRepository streaming =
        new JsonResourceRepository(json.toUri(), ROWS, TEMPLATE, mappings, null, STREAM);
    try {
      assertThat(inMemory.isStreaming()).isFalse();
      assertThat(streaming.isStreaming()).isTrue();

      for (String id : List.of("BE", "NL", "XX")) {
        Optional<Graph> inMemoryAnswer = inMemory.findByResource(user, resource(id), profile);
        Optional<Graph> streamingAnswer = streaming.findByResource(user, resource(id), profile);

        assertThat(streamingAnswer.isPresent()).isEqualTo(inMemoryAnswer.isPresent());
        if (inMemoryAnswer.isPresent()) {
          assertThat(triples(streamingAnswer.get()))
              .containsExactlyInAnyOrderElementsOf(triples(inMemoryAnswer.get()));
        }
      }
    } finally {
      inMemory.close();
      streaming.close();
    }
  }

  @Test
  void theSharedSettingsResolutionMatchesTheReaderSettings() {
    String previous = System.getProperty(JsonReaderSettings.THRESHOLD_PROPERTY);
    try {
      System.setProperty(JsonReaderSettings.THRESHOLD_PROPERTY, "1024");
      assertThat(
              SettingsResolution.resolve(
                  JsonReaderSettings.THRESHOLD_PROPERTY, JsonReaderSettings.THRESHOLD_ENV))
          .isEqualTo("1024");
      assertThat(JsonReaderSettings.resolve().streamThresholdBytes()).isEqualTo(1024L);
    } finally {
      if (previous == null) {
        System.clearProperty(JsonReaderSettings.THRESHOLD_PROPERTY);
      } else {
        System.setProperty(JsonReaderSettings.THRESHOLD_PROPERTY, previous);
      }
    }
  }

  /**
   * The triples of a graph as comparable strings, independent of the Graph implementation.
   * Collected with a {@link java.util.stream.Collectors} combiner, not a forEach into a shared set:
   * commons-rdf-simple's {@code Graph.stream()} is a <em>parallel</em> stream, so a forEach into a
   * plain HashSet races and loses triples intermittently.
   */
  private static Set<String> triples(Graph graph) {
    return graph.stream().map(JsonSharedModuleEquivalenceTest::render).collect(Collectors.toSet());
  }

  private static String render(Triple triple) {
    RDFTerm object = triple.getObject();
    String objectText;
    if (object instanceof IRI iri) {
      objectText = "IRI " + iri.getIRIString();
    } else {
      Literal literal = (Literal) object;
      objectText =
          "LITERAL "
              + literal.getLexicalForm()
              + "^^"
              + literal.getDatatype().getIRIString()
              + " @"
              + literal.getLanguageTag().orElse("");
    }
    String subject =
        triple.getSubject() instanceof IRI iri
            ? iri.getIRIString()
            : triple.getSubject().toString();
    return subject + " | " + triple.getPredicate().getIRIString() + " | " + objectText;
  }
}
