package be.vlaanderen.omgeving.spiegel.adapter.out.csv.repository;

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
 * Tests of the CSV data source (feature 043, FR-DS-02, phase 1) against a small classpath file of
 * four rows: a known id yields the mapped triples, an unknown id yields not found.
 */
class CsvResourceRepositoryTest {

  private static final String TEMPLATE = "https://example.org/id/{code}";
  private static final String NS = "https://example.org/ns/";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String XSD_INTEGER = "http://www.w3.org/2001/XMLSchema#integer";

  private static final List<CsvColumnMapping> COLUMNS =
      List.of(
          new CsvColumnMapping("code", NS + "code", null, null),
          new CsvColumnMapping("name", RDFS_LABEL, null, "nl"),
          new CsvColumnMapping("population", NS + "population", XSD_INTEGER, null),
          new CsvColumnMapping("note", NS + "note", null, null));

  private final RDF rdf = new SimpleRDF();
  private final UserContext user = UserContext.of("test", Set.of());
  private final Profile profile = new Profile("default");

  private final CsvResourceRepository repository =
      new CsvResourceRepository(URI.create("classpath:/countries.csv"), TEMPLATE, COLUMNS);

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
    // The empty note cell of the BE row produces no triple.
    assertThat(graph.size()).isEqualTo(3);
  }

  @Test
  void nonEmptyCellsAllBecomeTriples() {
    Optional<Graph> description = repository.findByResource(user, resource("NL"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/NL");
    assertThat(graph.contains(subject, rdf.createIRI(NS + "note"), rdf.createLiteral("Low lands")))
        .isTrue();
    assertThat(graph.size()).isEqualTo(4);
  }

  @Test
  void unknownIdYieldsNotFound() {
    assertThat(repository.findByResource(user, resource("XX"), profile)).isEmpty();
  }

  @Test
  void loadsFromAFilePathAndMergesRowsWithTheSameSubject(@TempDir Path dir) throws Exception {
    Path csv = dir.resolve("dup.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\nBE,Belgium\n");
    CsvResourceRepository fileRepository =
        new CsvResourceRepository(
            csv.toUri(), TEMPLATE, List.of(new CsvColumnMapping("name", RDFS_LABEL, null, null)));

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
  void aTemplateWithAnUnknownColumnFailsFast() {
    assertThatThrownBy(
            () ->
                new CsvResourceRepository(
                    URI.create("classpath:/countries.csv"),
                    "https://example.org/id/{unknown}",
                    COLUMNS))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aMissingFileFailsFast() {
    assertThatThrownBy(
            () ->
                new CsvResourceRepository(
                    URI.create("classpath:/does-not-exist.csv"), TEMPLATE, COLUMNS))
        .isInstanceOf(SourceException.class);
  }
}
