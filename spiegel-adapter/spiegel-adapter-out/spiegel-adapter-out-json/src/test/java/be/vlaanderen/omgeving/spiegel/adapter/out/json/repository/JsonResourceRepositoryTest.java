package be.vlaanderen.omgeving.spiegel.adapter.out.json.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.RDF;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of the JSON data source (feature 045, FR-DS-02, phase 1) against a small classpath file of
 * four records: a known id yields the mapped triples, an unknown id yields not found.
 */
class JsonResourceRepositoryTest {

  private static final String ROWS = "/items";
  private static final String TEMPLATE = "https://example.org/id/{/code}";
  private static final String NS = "https://example.org/ns/";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String XSD_INTEGER = "http://www.w3.org/2001/XMLSchema#integer";

  private static final List<JsonPointerMapping> MAPPINGS =
      List.of(
          new JsonPointerMapping("/code", NS + "code", null, null),
          new JsonPointerMapping("/name", RDFS_LABEL, null, "nl"),
          new JsonPointerMapping("/population", NS + "population", XSD_INTEGER, null),
          new JsonPointerMapping("/note", NS + "note", null, null),
          new JsonPointerMapping("/capital/name", NS + "capital", null, null));

  private final RDF rdf = new SimpleRDF();
  private final UserContext user = UserContext.of("test", Set.of());
  private final Profile profile = new Profile("default");

  private final JsonResourceRepository repository =
      new JsonResourceRepository(URI.create("classpath:/countries.json"), ROWS, TEMPLATE, MAPPINGS);

  private static SpResource resource(String localid) {
    return new SpResource("https://example.org", "/id", localid, "document", Map.of(), null);
  }

  @Test
  void knownIdYieldsTheMappedTriples() {
    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    assertThat(graph.contains(subject, rdf.createIRI(NS + "code"), rdf.createLiteral("BE")))
        .isTrue();
    assertThat(
            graph.contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Belgie", "nl")))
        .isTrue();
    assertThat(
            graph.contains(
                subject,
                rdf.createIRI(NS + "population"),
                rdf.createLiteral("11700000", rdf.createIRI(XSD_INTEGER))))
        .isTrue();
    // The nested value at /capital/name becomes a triple.
    assertThat(graph.contains(subject, rdf.createIRI(NS + "capital"), rdf.createLiteral("Brussel")))
        .isTrue();
    // The empty note of the BE record produces no triple.
    assertThat(graph.size()).isEqualTo(4);
  }

  @Test
  void anAbsentFieldYieldsNoTriple() {
    Optional<Graph> description = repository.findByResource(user, resource("FR"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/FR");
    // The FR record has no note key at all: no note triple, the other mapped values are there.
    assertThat(graph.contains(subject, rdf.createIRI(NS + "note"), rdf.createLiteral("Low lands")))
        .isFalse();
    assertThat(graph.size()).isEqualTo(4);
  }

  @Test
  void presentValuesAllBecomeTriples() {
    Optional<Graph> description = repository.findByResource(user, resource("NL"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/NL");
    assertThat(graph.contains(subject, rdf.createIRI(NS + "note"), rdf.createLiteral("Low lands")))
        .isTrue();
    assertThat(graph.size()).isEqualTo(5);
  }

  @Test
  void unknownIdYieldsNotFound() {
    assertThat(repository.findByResource(user, resource("XX"), profile)).isEmpty();
  }

  @Test
  void loadsFromAFilePathAndMergesRecordsWithTheSameSubject(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("dup.json");
    Files.writeString(
        json,
        "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"},{\"code\":\"BE\",\"name\":\"Belgium\"}]}");
    JsonResourceRepository fileRepository =
        new JsonResourceRepository(
            json.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new JsonPointerMapping("/name", RDFS_LABEL, null, null)));

    Optional<Graph> description = fileRepository.findByResource(user, resource("BE"), profile);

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
  void aRowsPointerThatDoesNotExistFailsFast() {
    assertThatThrownBy(
            () ->
                new JsonResourceRepository(
                    URI.create("classpath:/countries.json"), "/nonexistent", TEMPLATE, MAPPINGS))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aRowsPointerThatDoesNotHoldAnArrayFailsFast() {
    assertThatThrownBy(
            () ->
                new JsonResourceRepository(
                    URI.create("classpath:/countries.json"), "/items/0", TEMPLATE, MAPPINGS))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aRowsPointerThatIsNotValidJsonPointerFailsFast() {
    assertThatThrownBy(
            () ->
                new JsonResourceRepository(
                    URI.create("classpath:/countries.json"), "items", TEMPLATE, MAPPINGS))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void anInvalidMappingPointerFailsFast() {
    assertThatThrownBy(
            () ->
                new JsonResourceRepository(
                    URI.create("classpath:/countries.json"),
                    ROWS,
                    TEMPLATE,
                    List.of(new JsonPointerMapping("name", RDFS_LABEL, null, null))))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aMissingFileFailsFast() {
    assertThatThrownBy(
            () ->
                new JsonResourceRepository(
                    URI.create("classpath:/does-not-exist.json"), ROWS, TEMPLATE, MAPPINGS))
        .isInstanceOf(SourceException.class);
  }
}
