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
import java.util.stream.Collectors;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.RDF;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of the XML data source phase 2 (feature 080, FR-DS-02): IRI-valued XPath mappings, the
 * document's own {@code xml:lang} as the language fallback, and the threshold-based streaming
 * reader for large files, mirroring the CSV source (feature 065, ADR 0093).
 */
class XmlResourceRepositoryPhase2Test {

  private static final String ROWS = "/countries/country";
  private static final String TEMPLATE = "https://example.org/id/{code}";
  private static final String NS = "https://example.org/ns/";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String OWL_SAMEAS = "http://www.w3.org/2002/07/owl#sameAs";
  private static final String XSD_INTEGER = "http://www.w3.org/2001/XMLSchema#integer";

  private final RDF rdf = new SimpleRDF();
  private final UserContext user = UserContext.of("test", Set.of());
  private final Profile profile = new Profile("default");

  private static SpResource resource(String localid) {
    return new SpResource("https://example.org", "/id", localid, "document", Map.of(), null);
  }

  /** Generates an XML document with {@code count} records under {@code /countries/country}. */
  private static String generateCountries(int count) {
    StringBuilder xml = new StringBuilder("<countries>");
    for (int i = 0; i < count; i++) {
      xml.append("<country><code>C")
          .append(i)
          .append("</code><name>Country ")
          .append(i)
          .append("</name></country>");
    }
    return xml.append("</countries>").toString();
  }

  @Test
  void anIriMappingYieldsAnIriObject(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("iri.xml");
    Files.writeString(
        xml,
        "<countries><country><code>BE</code>"
            + "<same-as>https://example.org/id/NL</same-as>"
            + "</country></countries>");
    XmlResourceRepository repository =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new XmlXPathMapping("same-as", OWL_SAMEAS, null, null, true)));

    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    // The object is an IRI resource, not a literal.
    assertThat(
            graph.contains(
                subject, rdf.createIRI(OWL_SAMEAS), rdf.createIRI("https://example.org/id/NL")))
        .isTrue();
    assertThat(
            graph.contains(
                subject, rdf.createIRI(OWL_SAMEAS), rdf.createLiteral("https://example.org/id/NL")))
        .isFalse();
    assertThat(graph.size()).isEqualTo(1);
  }

  @Test
  void aBlankValueOnAnIriMappingYieldsNoTriple(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("iri-blank.xml");
    Files.writeString(
        xml,
        "<countries><country><code>BE</code><same-as>  </same-as></country>"
            + "<country><code>NL</code></country></countries>");
    XmlResourceRepository repository =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new XmlXPathMapping("same-as", OWL_SAMEAS, null, null, true)));

    // A blank value yields no triple; an absent element yields no triple either.
    assertThat(repository.findByResource(user, resource("BE"), profile)).isEmpty();
    assertThat(repository.findByResource(user, resource("NL"), profile)).isEmpty();
  }

  @Test
  void anIriMappingIgnoresDatatypeAndLanguage(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("iri-ignores.xml");
    Files.writeString(
        xml,
        "<countries><country><code>BE</code>"
            + "<same-as>https://example.org/id/NL</same-as>"
            + "</country></countries>");
    XmlResourceRepository repository =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new XmlXPathMapping("same-as", OWL_SAMEAS, XSD_INTEGER, "nl", true)));

    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);

    assertThat(description).isPresent();
    assertThat(
            description
                .get()
                .contains(
                    rdf.createIRI("https://example.org/id/BE"),
                    rdf.createIRI(OWL_SAMEAS),
                    rdf.createIRI("https://example.org/id/NL")))
        .isTrue();
  }

  @Test
  void theDocumentXmlLangTagsALiteralWhenTheMappingDeclaresNoLanguage(@TempDir Path dir)
      throws Exception {
    Path xml = dir.resolve("lang.xml");
    Files.writeString(
        xml,
        "<countries xml:lang=\"nl\"><country><code>BE</code><name>Belgie</name></country>"
            + "</countries>");
    XmlResourceRepository repository =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new XmlXPathMapping("name", RDFS_LABEL, null, null)));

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
  void theNearestXmlLangWins(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("lang-nearest.xml");
    Files.writeString(
        xml,
        "<countries xml:lang=\"nl\"><country><code>BE</code>"
            + "<name>Belgie</name>"
            + "<capital xml:lang=\"fr\"><name>Bruxelles</name></capital>"
            + "</country></countries>");
    XmlResourceRepository repository =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            TEMPLATE,
            List.of(
                new XmlXPathMapping("name", RDFS_LABEL, null, null),
                new XmlXPathMapping("capital/name", NS + "capital", null, null)));

    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    // The root's xml:lang tags the name; the nearer xml:lang of the capital tags its name.
    assertThat(
            graph.contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Belgie", "nl")))
        .isTrue();
    assertThat(
            graph.contains(
                subject, rdf.createIRI(NS + "capital"), rdf.createLiteral("Bruxelles", "fr")))
        .isTrue();
  }

  @Test
  void theMappingLanguageWinsOverTheDocumentXmlLang(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("lang-precedence.xml");
    Files.writeString(
        xml,
        "<countries xml:lang=\"nl\"><country><code>BE</code><name>Belgie</name></country>"
            + "</countries>");
    XmlResourceRepository repository =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new XmlXPathMapping("name", RDFS_LABEL, null, "en")));

    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    assertThat(
            graph.contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Belgie", "en")))
        .isTrue();
    assertThat(
            graph.contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Belgie", "nl")))
        .isFalse();
  }

  @Test
  void theMappingDatatypeWinsOverTheDocumentXmlLang(@TempDir Path dir) throws Exception {
    // A typed literal cannot carry a language tag, so an explicit datatype beats the document's
    // xml:lang.
    Path xml = dir.resolve("lang-datatype.xml");
    Files.writeString(
        xml,
        "<countries xml:lang=\"nl\"><country><code>BE</code><population>11700000</population>"
            + "</country></countries>");
    XmlResourceRepository repository =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new XmlXPathMapping("population", NS + "population", XSD_INTEGER, null)));

    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);

    assertThat(description).isPresent();
    assertThat(
            description
                .get()
                .contains(
                    rdf.createIRI("https://example.org/id/BE"),
                    rdf.createIRI(NS + "population"),
                    rdf.createLiteral("11700000", rdf.createIRI(XSD_INTEGER))))
        .isTrue();
  }

  @Test
  void anEmptyXmlLangUndeclaresTheLanguage(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("lang-empty.xml");
    Files.writeString(
        xml,
        "<countries xml:lang=\"nl\"><country><code>BE</code>"
            + "<name xml:lang=\"\">Belgie</name>"
            + "</country></countries>");
    XmlResourceRepository repository =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new XmlXPathMapping("name", RDFS_LABEL, null, null)));

    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);

    assertThat(description).isPresent();
    Graph graph = description.get();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    // The empty xml:lang on the value element undeclares the root's language: a plain literal.
    assertThat(graph.contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Belgie")))
        .isTrue();
    assertThat(
            graph.contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Belgie", "nl")))
        .isFalse();
  }

  @Test
  void anAttributeValueReadsTheXmlLangOfItsElement(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("lang-attribute.xml");
    Files.writeString(
        xml,
        "<countries><country code=\"BE\" xml:lang=\"nl\"><name>Belgie</name></country>"
            + "</countries>");
    XmlResourceRepository repository =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            "https://example.org/id/{@code}",
            List.of(new XmlXPathMapping("@code", NS + "code", null, null)));

    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);

    assertThat(description).isPresent();
    assertThat(
            description
                .get()
                .contains(
                    rdf.createIRI("https://example.org/id/BE"),
                    rdf.createIRI(NS + "code"),
                    rdf.createLiteral("BE", "nl")))
        .isTrue();
  }

  @Test
  void aFileAboveTheThresholdIsStreamedPerQuery(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("large.xml");
    Files.writeString(xml, generateCountries(5));
    XmlResourceRepository streaming =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new XmlXPathMapping("name", RDFS_LABEL, null, null)),
            null,
            2);

    assertThat(streaming.isStreaming()).isTrue();
    Optional<Graph> description = streaming.findByResource(user, resource("C3"), profile);
    assertThat(description).isPresent();
    assertThat(
            description
                .get()
                .contains(
                    rdf.createIRI("https://example.org/id/C3"),
                    rdf.createIRI(RDFS_LABEL),
                    rdf.createLiteral("Country 3")))
        .isTrue();
  }

  @Test
  void aStreamedSourceAnswersExactlyWhatAnInMemoryIndexWould(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("both-modes.xml");
    Files.writeString(
        xml,
        "<countries xml:lang=\"nl\">"
            + "<country><code>BE</code><name>Belgie</name>"
            + "<same-as>https://example.org/id/NL</same-as></country>"
            + "<country><code>BE</code><name>Belgium</name></country>"
            + "<country><code>NL</code><name>Nederland</name></country>"
            + "</countries>");
    List<XmlXPathMapping> mappings =
        List.of(
            new XmlXPathMapping("name", RDFS_LABEL, null, null),
            new XmlXPathMapping("same-as", OWL_SAMEAS, null, null, true));
    XmlResourceRepository indexed =
        new XmlResourceRepository(xml.toUri(), ROWS, TEMPLATE, mappings, null, 100);
    XmlResourceRepository streaming =
        new XmlResourceRepository(xml.toUri(), ROWS, TEMPLATE, mappings, null, 0);

    assertThat(indexed.isStreaming()).isFalse();
    assertThat(streaming.isStreaming()).isTrue();
    for (String id : List.of("BE", "NL")) {
      Optional<Graph> expected = indexed.findByResource(user, resource(id), profile);
      Optional<Graph> actual = streaming.findByResource(user, resource(id), profile);
      assertThat(actual.isPresent()).isEqualTo(expected.isPresent());
      if (expected.isPresent()) {
        // Same triples in both modes — including the merged records, the IRI object and the
        // document's xml:lang.
        assertThat(actual.get().stream().collect(Collectors.toSet()))
            .isEqualTo(expected.get().stream().collect(Collectors.toSet()));
      }
    }
    // An unknown id yields not found in both modes.
    assertThat(streaming.findByResource(user, resource("XX"), profile)).isEmpty();
  }

  @Test
  void aStreamedSourceCarriesTheInScopeXmlLangOntoEachRecord(@TempDir Path dir) throws Exception {
    // The xml:lang lives on the root, above the record elements: streaming must propagate it onto
    // each record, so a streamed source tags its literals exactly like the in-memory read.
    Path xml = dir.resolve("stream-lang.xml");
    Files.writeString(
        xml,
        "<countries xml:lang=\"nl\">"
            + "<country><code>BE</code><name>Belgie</name></country>"
            + "<country><code>FR</code><name xml:lang=\"fr\">France</name></country>"
            + "</countries>");
    XmlResourceRepository streaming =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new XmlXPathMapping("name", RDFS_LABEL, null, null)),
            null,
            0);

    assertThat(streaming.isStreaming()).isTrue();
    Optional<Graph> be = streaming.findByResource(user, resource("BE"), profile);
    Optional<Graph> fr = streaming.findByResource(user, resource("FR"), profile);
    assertThat(be).isPresent();
    assertThat(fr).isPresent();
    // The root's xml:lang is inherited; the record's own xml:lang wins over it.
    assertThat(
            be.get()
                .contains(
                    rdf.createIRI("https://example.org/id/BE"),
                    rdf.createIRI(RDFS_LABEL),
                    rdf.createLiteral("Belgie", "nl")))
        .isTrue();
    assertThat(
            fr.get()
                .contains(
                    rdf.createIRI("https://example.org/id/FR"),
                    rdf.createIRI(RDFS_LABEL),
                    rdf.createLiteral("France", "fr")))
        .isTrue();
  }

  @Test
  void aStreamedSourceFailsTheQueryLoudlyWhenTheFileBecomesUnparseable(@TempDir Path dir)
      throws Exception {
    Path xml = dir.resolve("stream-broken.xml");
    Files.writeString(xml, generateCountries(3));
    XmlResourceRepository streaming =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new XmlXPathMapping("name", RDFS_LABEL, null, null)),
            null,
            0);
    assertThat(streaming.findByResource(user, resource("C0"), profile)).isPresent();

    Files.writeString(xml, "<countries><country><code>C0</code>");

    assertThatThrownBy(() -> streaming.findByResource(user, resource("C0"), profile))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aNegativeMaxInMemoryRowsFailsFast() {
    assertThatThrownBy(
            () ->
                new XmlResourceRepository(
                    URI.create("classpath:/countries.xml"),
                    ROWS,
                    TEMPLATE,
                    List.of(new XmlXPathMapping("name", RDFS_LABEL, null, null)),
                    null,
                    -1))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aStreamedSourceWithAnAbsoluteMappingXPathFailsFast(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("absolute-mapping.xml");
    Files.writeString(xml, generateCountries(3));
    List<XmlXPathMapping> mappings =
        List.of(new XmlXPathMapping("/countries/country/name", RDFS_LABEL, null, null));

    // The same mapping keeps working on a small file, where the record is read in memory.
    Path small = dir.resolve("absolute-mapping-small.xml");
    Files.writeString(small, generateCountries(1));
    XmlResourceRepository indexed =
        new XmlResourceRepository(small.toUri(), ROWS, TEMPLATE, mappings, null, 100);
    assertThat(indexed.isStreaming()).isFalse();
    assertThat(indexed.findByResource(user, resource("C0"), profile)).isPresent();

    // Above the threshold the record is read alone, so the absolute XPath fails the boot instead
    // of silently matching nothing.
    assertThatThrownBy(
            () -> new XmlResourceRepository(xml.toUri(), ROWS, TEMPLATE, mappings, null, 0))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aStreamedSourceWithAParentStepInTheSubjectTemplateFailsFast(@TempDir Path dir)
      throws Exception {
    Path xml = dir.resolve("parent-template.xml");
    Files.writeString(xml, generateCountries(3));

    assertThatThrownBy(
            () ->
                new XmlResourceRepository(
                    xml.toUri(),
                    ROWS,
                    "https://example.org/id/{../code}",
                    List.of(new XmlXPathMapping("name", RDFS_LABEL, null, null)),
                    null,
                    0))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aNonSimpleRowsXPathKeepsTheInMemoryReadAtAnySize(@TempDir Path dir) throws Exception {
    // A rows XPath with a predicate is not streamable: it keeps the phase-1 in-memory read, even
    // with a threshold of 0. Extending the streamable subset is a named later phase.
    Path xml = dir.resolve("predicate-rows.xml");
    Files.writeString(xml, generateCountries(3));
    XmlResourceRepository repository =
        new XmlResourceRepository(
            xml.toUri(),
            "/countries/country[code]",
            TEMPLATE,
            List.of(new XmlXPathMapping("name", RDFS_LABEL, null, null)),
            null,
            0);

    assertThat(repository.isStreaming()).isFalse();
    assertThat(repository.findByResource(user, resource("C1"), profile)).isPresent();
  }

  @Test
  void aReloadReEvaluatesTheThreshold(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("growing.xml");
    Files.writeString(xml, generateCountries(2));
    FileTime original = Files.getLastModifiedTime(xml);
    XmlResourceRepository reloading =
        new XmlResourceRepository(
            xml.toUri(),
            ROWS,
            TEMPLATE,
            List.of(new XmlXPathMapping("name", RDFS_LABEL, null, null)),
            0,
            3);
    assertThat(reloading.isStreaming()).isFalse();
    assertThat(reloading.findByResource(user, resource("C0"), profile)).isPresent();

    // The file grows past the threshold: the reload flips the source to streaming.
    Files.writeString(xml, generateCountries(5));
    Files.setLastModifiedTime(xml, FileTime.fromMillis(original.toMillis() + 10_000));

    assertThat(reloading.findByResource(user, resource("C4"), profile)).isPresent();
    assertThat(reloading.isStreaming()).isTrue();
  }
}
