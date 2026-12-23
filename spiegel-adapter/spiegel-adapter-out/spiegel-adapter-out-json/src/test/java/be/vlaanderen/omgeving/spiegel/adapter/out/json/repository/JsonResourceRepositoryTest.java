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
import java.nio.file.attribute.FileTime;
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
          new JsonPointerMapping("/code", NS + "code", null, null, false),
          new JsonPointerMapping("/name", RDFS_LABEL, null, "nl", false),
          new JsonPointerMapping("/population", NS + "population", XSD_INTEGER, null, false),
          new JsonPointerMapping("/note", NS + "note", null, null, false),
          new JsonPointerMapping("/capital/name", NS + "capital", null, null, false));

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
            List.of(new JsonPointerMapping("/name", RDFS_LABEL, null, null, false)));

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
                    List.of(new JsonPointerMapping("name", RDFS_LABEL, null, null, false))))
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

  @Test
  void anIriPointerYieldsAResourceTriple(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("iri.json");
    Files.writeString(
        json,
        "{\"items\":[{\"code\":\"BE\",\"seeAlso\":\"https://example.org/countries/BE\","
            + "\"blank\":\"\"}]}");
    JsonResourceRepository iriRepository =
        new JsonResourceRepository(
            json.toUri(),
            ROWS,
            TEMPLATE,
            List.of(
                new JsonPointerMapping("/seeAlso", NS + "seeAlso", null, null, true),
                new JsonPointerMapping("/blank", NS + "blank", null, null, true),
                new JsonPointerMapping("/code", NS + "code", null, null, false)));

    Optional<Graph> description = iriRepository.findByResource(user, resource("BE"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    IRI seeAlso = rdf.createIRI(NS + "seeAlso");
    // The object is an IRI resource with the exact value, not a literal (feature 050).
    assertThat(graph.contains(subject, seeAlso, rdf.createIRI("https://example.org/countries/BE")))
        .isTrue();
    assertThat(
            graph.contains(subject, seeAlso, rdf.createLiteral("https://example.org/countries/BE")))
        .isFalse();
    // A literal pointer still yields a literal.
    assertThat(graph.contains(subject, rdf.createIRI(NS + "code"), rdf.createLiteral("BE")))
        .isTrue();
    // The empty value of the iri pointer yields no triple.
    assertThat(graph.size()).isEqualTo(2);
  }

  @Test
  void anInvalidPredicateIriInTheMappingFailsFast() {
    assertThatThrownBy(
            () ->
                new JsonResourceRepository(
                    URI.create("classpath:/countries.json"),
                    ROWS,
                    TEMPLATE,
                    List.of(new JsonPointerMapping("/code", "not a valid IRI", null, null, true))))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void reloadPicksUpAModifiedFileOnTheNextQuery(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("reload.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"}]}");
    FileTime original = Files.getLastModifiedTime(json);
    JsonResourceRepository reloading =
        new JsonResourceRepository(
            json.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new JsonPointerMapping("/name", RDFS_LABEL, null, null, false)),
            0);
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    IRI label = rdf.createIRI(RDFS_LABEL);
    assertThat(
            reloading
                .findByResource(user, resource("BE"), profile)
                .get()
                .contains(subject, label, rdf.createLiteral("Belgie")))
        .isTrue();

    Files.writeString(json, "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgium\"}]}");
    Files.setLastModifiedTime(json, FileTime.fromMillis(original.toMillis() + 10_000));

    Optional<Graph> after = reloading.findByResource(user, resource("BE"), profile);
    assertThat(after).isPresent();
    assertThat(after.get().contains(subject, label, rdf.createLiteral("Belgium"))).isTrue();
    assertThat(after.get().contains(subject, label, rdf.createLiteral("Belgie"))).isFalse();
  }

  @Test
  void disabledReloadKeepsServingTheOriginalContent(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("static.json");
    Files.writeString(json, "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgie\"}]}");
    FileTime original = Files.getLastModifiedTime(json);
    JsonResourceRepository noReload =
        new JsonResourceRepository(
            json.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new JsonPointerMapping("/name", RDFS_LABEL, null, null, false)));

    Files.writeString(json, "{\"items\":[{\"code\":\"BE\",\"name\":\"Belgium\"}]}");
    Files.setLastModifiedTime(json, FileTime.fromMillis(original.toMillis() + 10_000));

    Optional<Graph> description = noReload.findByResource(user, resource("BE"), profile);
    assertThat(description).isPresent();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    IRI label = rdf.createIRI(RDFS_LABEL);
    assertThat(description.get().contains(subject, label, rdf.createLiteral("Belgie"))).isTrue();
    assertThat(description.get().contains(subject, label, rdf.createLiteral("Belgium"))).isFalse();
  }

  @Test
  void reloadOnAClasspathLocationFailsFast() {
    assertThatThrownBy(
            () ->
                new JsonResourceRepository(
                    URI.create("classpath:/countries.json"), ROWS, TEMPLATE, MAPPINGS, 1))
        .isInstanceOf(SourceException.class);
  }
}
