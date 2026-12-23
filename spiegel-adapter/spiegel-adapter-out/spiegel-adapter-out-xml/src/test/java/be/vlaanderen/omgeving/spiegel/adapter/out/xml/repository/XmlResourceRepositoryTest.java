package be.vlaanderen.omgeving.spiegel.adapter.out.xml.repository;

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
 * Tests of the XML data source (feature 057, FR-DS-02, phase 1) against a small classpath file of
 * four records: a known id yields the mapped triples, an unknown id yields not found.
 */
class XmlResourceRepositoryTest {

  private static final String ROWS = "/countries/country";
  private static final String TEMPLATE = "https://example.org/id/{code}";
  private static final String NS = "https://example.org/ns/";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String XSD_INTEGER = "http://www.w3.org/2001/XMLSchema#integer";

  private static final List<XmlXPathMapping> MAPPINGS =
      List.of(
          new XmlXPathMapping("code", NS + "code", null, null),
          new XmlXPathMapping("name", RDFS_LABEL, null, "nl"),
          new XmlXPathMapping("population", NS + "population", XSD_INTEGER, null),
          new XmlXPathMapping("note", NS + "note", null, null),
          new XmlXPathMapping("capital/name", NS + "capital", null, null));

  private final RDF rdf = new SimpleRDF();
  private final UserContext user = UserContext.of("test", Set.of());
  private final Profile profile = new Profile("default");

  private final XmlResourceRepository repository =
      new XmlResourceRepository(URI.create("classpath:/countries.xml"), ROWS, TEMPLATE, MAPPINGS);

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
    // The nested value at capital/name becomes a triple.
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
    // The FR record has no note element at all: no note triple, the other mapped values are there.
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
    Path xml = dir.resolve("dup.xml");
    Files.writeString(
        xml,
        "<countries>"
            + "<country><code>BE</code><name>Belgie</name></country>"
            + "<country><code>BE</code><name>Belgium</name></country>"
            + "</countries>");
    XmlResourceRepository fileRepository =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new XmlXPathMapping("name", RDFS_LABEL, null, null)));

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
  void anAttributeXPathYieldsATriple(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("attr.xml");
    Files.writeString(
        xml, "<countries><country code=\"BE\"><name>Belgie</name></country></countries>");
    XmlResourceRepository attributeRepository =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            "https://example.org/id/{@code}",
            List.of(
                new XmlXPathMapping("@code", NS + "code", null, null),
                new XmlXPathMapping("name", RDFS_LABEL, null, null)));

    Optional<Graph> description = attributeRepository.findByResource(user, resource("BE"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    assertThat(graph.contains(subject, rdf.createIRI(NS + "code"), rdf.createLiteral("BE")))
        .isTrue();
    assertThat(graph.contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Belgie")))
        .isTrue();
    assertThat(graph.size()).isEqualTo(2);
  }

  @Test
  void aRowsXPathThatSelectsNothingFailsFast() {
    assertThatThrownBy(
            () ->
                new XmlResourceRepository(
                    URI.create("classpath:/countries.xml"), "/nonexistent", TEMPLATE, MAPPINGS))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aRowsXPathThatIsNotValidXPathFailsFast() {
    assertThatThrownBy(
            () ->
                new XmlResourceRepository(
                    URI.create("classpath:/countries.xml"), "/countries[", TEMPLATE, MAPPINGS))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void anInvalidMappingXPathFailsFast() {
    assertThatThrownBy(
            () ->
                new XmlResourceRepository(
                    URI.create("classpath:/countries.xml"),
                    ROWS,
                    TEMPLATE,
                    List.of(new XmlXPathMapping("name[", RDFS_LABEL, null, null))))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void anInvalidSubjectTemplatePlaceholderFailsFast() {
    assertThatThrownBy(
            () ->
                new XmlResourceRepository(
                    URI.create("classpath:/countries.xml"),
                    ROWS,
                    "https://example.org/id/{code[}",
                    MAPPINGS))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aMissingSubjectTemplateFailsFast() {
    assertThatThrownBy(
            () ->
                new XmlResourceRepository(
                    URI.create("classpath:/countries.xml"), ROWS, null, MAPPINGS))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aMissingFileFailsFast() {
    assertThatThrownBy(
            () ->
                new XmlResourceRepository(
                    URI.create("classpath:/does-not-exist.xml"), ROWS, TEMPLATE, MAPPINGS))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aFileWithADoctypeDeclIsRefused(@TempDir Path dir) throws Exception {
    // Secure processing: DTDs are disallowed, so no external entity can ever be read (no XXE).
    Path xml = dir.resolve("doctype.xml");
    Files.writeString(
        xml,
        "<?xml version=\"1.0\"?>"
            + "<!DOCTYPE countries [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>"
            + "<countries><country><code>BE</code><name>&xxe;</name></country></countries>");

    assertThatThrownBy(() -> new XmlResourceRepository(xml.toUri(), ROWS, TEMPLATE, MAPPINGS))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void anInvalidPredicateIriInTheMappingFailsFast() {
    assertThatThrownBy(
            () ->
                new XmlResourceRepository(
                    URI.create("classpath:/countries.xml"),
                    ROWS,
                    TEMPLATE,
                    List.of(new XmlXPathMapping("code", "not a valid IRI", null, null))))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aNegativeReloadSecondsFailsFast() {
    assertThatThrownBy(
            () ->
                new XmlResourceRepository(
                    URI.create("classpath:/countries.xml"), ROWS, TEMPLATE, MAPPINGS, -1))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void reloadPicksUpAModifiedFileOnTheNextQuery(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("reload.xml");
    Files.writeString(
        xml, "<countries><country><code>BE</code><name>Belgie</name></country></countries>");
    FileTime original = Files.getLastModifiedTime(xml);
    XmlResourceRepository reloading =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new XmlXPathMapping("name", RDFS_LABEL, null, null)),
            0);
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    IRI label = rdf.createIRI(RDFS_LABEL);
    assertThat(
            reloading
                .findByResource(user, resource("BE"), profile)
                .get()
                .contains(subject, label, rdf.createLiteral("Belgie")))
        .isTrue();

    Files.writeString(
        xml, "<countries><country><code>BE</code><name>Belgium</name></country></countries>");
    Files.setLastModifiedTime(xml, FileTime.fromMillis(original.toMillis() + 10_000));

    Optional<Graph> after = reloading.findByResource(user, resource("BE"), profile);
    assertThat(after).isPresent();
    assertThat(after.get().contains(subject, label, rdf.createLiteral("Belgium"))).isTrue();
    assertThat(after.get().contains(subject, label, rdf.createLiteral("Belgie"))).isFalse();
  }

  @Test
  void disabledReloadKeepsServingTheOriginalContent(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("static.xml");
    Files.writeString(
        xml, "<countries><country><code>BE</code><name>Belgie</name></country></countries>");
    FileTime original = Files.getLastModifiedTime(xml);
    XmlResourceRepository noReload =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new XmlXPathMapping("name", RDFS_LABEL, null, null)));

    Files.writeString(
        xml, "<countries><country><code>BE</code><name>Belgium</name></country></countries>");
    Files.setLastModifiedTime(xml, FileTime.fromMillis(original.toMillis() + 10_000));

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
                new XmlResourceRepository(
                    URI.create("classpath:/countries.xml"), ROWS, TEMPLATE, MAPPINGS, 1))
        .isInstanceOf(SourceException.class);
  }
}
