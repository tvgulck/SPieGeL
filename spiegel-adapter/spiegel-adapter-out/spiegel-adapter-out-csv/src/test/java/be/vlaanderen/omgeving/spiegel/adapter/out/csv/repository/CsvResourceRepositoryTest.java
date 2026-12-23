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
          new CsvColumnMapping("code", NS + "code", null, null, false),
          new CsvColumnMapping("name", RDFS_LABEL, null, "nl", false),
          new CsvColumnMapping("population", NS + "population", XSD_INTEGER, null, false),
          new CsvColumnMapping("note", NS + "note", null, null, false));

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
            csv.toUri(),
            TEMPLATE,
            List.of(new CsvColumnMapping("name", RDFS_LABEL, null, null, false)));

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

  @Test
  void anIriColumnYieldsAResourceTriple(@TempDir Path dir) throws Exception {
    Path csv = dir.resolve("iri.csv");
    Files.writeString(csv, "code,seeAlso,blank\nBE,https://example.org/countries/BE,\n");
    CsvResourceRepository iriRepository =
        new CsvResourceRepository(
            csv.toUri(),
            TEMPLATE,
            List.of(
                new CsvColumnMapping("seeAlso", NS + "seeAlso", null, null, true),
                new CsvColumnMapping("blank", NS + "blank", null, null, true),
                new CsvColumnMapping("code", NS + "code", null, null, false)));

    Optional<Graph> description = iriRepository.findByResource(user, resource("BE"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    IRI seeAlso = rdf.createIRI(NS + "seeAlso");
    // The object is an IRI resource with the exact cell value, not a literal (feature 050).
    assertThat(graph.contains(subject, seeAlso, rdf.createIRI("https://example.org/countries/BE")))
        .isTrue();
    assertThat(
            graph.contains(subject, seeAlso, rdf.createLiteral("https://example.org/countries/BE")))
        .isFalse();
    // A literal column still yields a literal.
    assertThat(graph.contains(subject, rdf.createIRI(NS + "code"), rdf.createLiteral("BE")))
        .isTrue();
    // The blank cell of the iri column yields no triple.
    assertThat(graph.size()).isEqualTo(2);
  }

  @Test
  void anInvalidPredicateIriInTheMappingFailsFast() {
    assertThatThrownBy(
            () ->
                new CsvResourceRepository(
                    URI.create("classpath:/countries.csv"),
                    TEMPLATE,
                    List.of(new CsvColumnMapping("code", "not a valid IRI", null, null, true))))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aRelativePredicateIriInTheMappingFailsFast() {
    assertThatThrownBy(
            () ->
                new CsvResourceRepository(
                    URI.create("classpath:/countries.csv"),
                    TEMPLATE,
                    List.of(new CsvColumnMapping("code", "example.org/ns/code", null, null, true))))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void reloadPicksUpAModifiedFileOnTheNextQuery(@TempDir Path dir) throws Exception {
    Path csv = dir.resolve("reload.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    FileTime original = Files.getLastModifiedTime(csv);
    CsvResourceRepository reloading =
        new CsvResourceRepository(
            csv.toUri(),
            TEMPLATE,
            List.of(new CsvColumnMapping("name", RDFS_LABEL, null, null, false)),
            0);
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    IRI label = rdf.createIRI(RDFS_LABEL);
    assertThat(
            reloading
                .findByResource(user, resource("BE"), profile)
                .get()
                .contains(subject, label, rdf.createLiteral("Belgie")))
        .isTrue();

    Files.writeString(csv, "code,name\nBE,Belgium\n");
    Files.setLastModifiedTime(csv, FileTime.fromMillis(original.toMillis() + 10_000));

    Optional<Graph> after = reloading.findByResource(user, resource("BE"), profile);
    assertThat(after).isPresent();
    assertThat(after.get().contains(subject, label, rdf.createLiteral("Belgium"))).isTrue();
    assertThat(after.get().contains(subject, label, rdf.createLiteral("Belgie"))).isFalse();
  }

  @Test
  void disabledReloadKeepsServingTheOriginalContent(@TempDir Path dir) throws Exception {
    Path csv = dir.resolve("static.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    FileTime original = Files.getLastModifiedTime(csv);
    CsvResourceRepository noReload =
        new CsvResourceRepository(
            csv.toUri(),
            TEMPLATE,
            List.of(new CsvColumnMapping("name", RDFS_LABEL, null, null, false)));

    Files.writeString(csv, "code,name\nBE,Belgium\n");
    Files.setLastModifiedTime(csv, FileTime.fromMillis(original.toMillis() + 10_000));

    Optional<Graph> description = noReload.findByResource(user, resource("BE"), profile);
    assertThat(description).isPresent();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    IRI label = rdf.createIRI(RDFS_LABEL);
    assertThat(description.get().contains(subject, label, rdf.createLiteral("Belgie"))).isTrue();
    assertThat(description.get().contains(subject, label, rdf.createLiteral("Belgium"))).isFalse();
  }

  @Test
  void reloadWithinTheCheckIntervalKeepsServingTheBootContent(@TempDir Path dir) throws Exception {
    Path csv = dir.resolve("throttle.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    FileTime original = Files.getLastModifiedTime(csv);
    CsvResourceRepository reloading =
        new CsvResourceRepository(
            csv.toUri(),
            TEMPLATE,
            List.of(new CsvColumnMapping("name", RDFS_LABEL, null, null, false)),
            3600);

    Files.writeString(csv, "code,name\nBE,Belgium\n");
    Files.setLastModifiedTime(csv, FileTime.fromMillis(original.toMillis() + 10_000));

    // The first modification check is only due an hour after boot: the boot content is served.
    Optional<Graph> description = reloading.findByResource(user, resource("BE"), profile);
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
                new CsvResourceRepository(
                    URI.create("classpath:/countries.csv"), TEMPLATE, COLUMNS, 1))
        .isInstanceOf(SourceException.class);
  }
}
