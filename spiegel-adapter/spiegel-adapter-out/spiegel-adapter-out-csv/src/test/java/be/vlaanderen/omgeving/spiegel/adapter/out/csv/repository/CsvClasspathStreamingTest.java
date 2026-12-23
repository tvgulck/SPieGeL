package be.vlaanderen.omgeving.spiegel.adapter.out.csv.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.net.URI;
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

/**
 * Tests of the {@code classpath:} reading of the CSV data source above the in-memory threshold
 * (feature 075, ADR 0103): a classpath resource beyond the threshold is streamed per query — the
 * row-count threshold of feature 065 works uniformly for {@code classpath:} and file locations —
 * and answers exactly what the in-memory index would. Mirrors {@code JsonClasspathStreamingTest} in
 * the JSON module, which spools a large {@code classpath:} resource to a temporary file instead of
 * re-streaming it.
 */
class CsvClasspathStreamingTest {

  private static final URI COUNTRIES = URI.create("classpath:/countries.csv");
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

  private static SpResource resource(String localid) {
    return new SpResource("https://example.org", "/id", localid, "document", Map.of(), null);
  }

  /**
   * FR-DS-02 (declarative CSV file-mapping clause): the subject template and column mappings still
   * yield the mapped RDF triples when a {@code classpath:} CSV is streamed above the in-memory
   * threshold.
   */
  @Test
  void aClasspathResourceAboveTheThresholdStreamsPerQuery() {
    // countries.csv has four data rows; a threshold of two puts it above the threshold.
    CsvResourceRepository repository =
        new CsvResourceRepository(COUNTRIES, TEMPLATE, COLUMNS, null, 2);

    assertThat(repository.isStreaming()).isTrue();

    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);
    assertThat(description).isPresent();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    assertThat(
            description
                .get()
                .contains(subject, rdf.createIRI(NS + "code"), rdf.createLiteral("BE")))
        .isTrue();
    assertThat(
            description
                .get()
                .contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Belgie", "nl")))
        .isTrue();
    assertThat(
            description
                .get()
                .contains(
                    subject,
                    rdf.createIRI(NS + "population"),
                    rdf.createLiteral("11700000", rdf.createIRI(XSD_INTEGER))))
        .isTrue();
    // The empty note cell produces no triple.
    assertThat(description.get().size()).isEqualTo(3);

    // The stream reaches the last row of the resource, and an unknown id answers not found.
    assertThat(repository.findByResource(user, resource("DE"), profile)).isPresent();
    assertThat(repository.findByResource(user, resource("XX"), profile)).isEmpty();
  }

  @Test
  void aClasspathResourceAtTheThresholdKeepsTheInMemoryIndex() {
    // The threshold is inclusive: four data rows at a threshold of four stay in memory.
    CsvResourceRepository repository =
        new CsvResourceRepository(COUNTRIES, TEMPLATE, COLUMNS, null, 4);

    assertThat(repository.isStreaming()).isFalse();
    assertThat(repository.findByResource(user, resource("BE"), profile)).isPresent();
  }

  @Test
  void streamedAndIndexedClasspathAnswersAreIdentical() {
    CsvResourceRepository indexed =
        new CsvResourceRepository(COUNTRIES, TEMPLATE, COLUMNS, null, 4);
    CsvResourceRepository streamed =
        new CsvResourceRepository(COUNTRIES, TEMPLATE, COLUMNS, null, 2);
    assertThat(indexed.isStreaming()).isFalse();
    assertThat(streamed.isStreaming()).isTrue();

    for (String id : List.of("BE", "NL", "FR", "DE", "XX")) {
      Optional<Graph> indexedAnswer = indexed.findByResource(user, resource(id), profile);
      Optional<Graph> streamedAnswer = streamed.findByResource(user, resource(id), profile);

      assertThat(streamedAnswer.isPresent()).isEqualTo(indexedAnswer.isPresent());
      if (indexedAnswer.isPresent()) {
        assertThat(triples(streamedAnswer.get()))
            .containsExactlyInAnyOrderElementsOf(triples(indexedAnswer.get()));
      }
    }
  }

  @Test
  void anUnparseableClasspathResourceAboveTheThresholdFailsTheBoot() {
    assertThatThrownBy(
            () ->
                new CsvResourceRepository(
                    URI.create("classpath:/broken.csv"), TEMPLATE, COLUMNS, null, 0))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aMissingClasspathResourceFailsFastWhenStreaming() {
    assertThatThrownBy(
            () ->
                new CsvResourceRepository(
                    URI.create("classpath:/does-not-exist.csv"), TEMPLATE, COLUMNS, null, 0))
        .isInstanceOf(SourceException.class);
  }

  /**
   * The triples of a graph as comparable strings, independent of the Graph implementation.
   * Collected with a {@link java.util.stream.Collectors} combiner, not a forEach into a shared set:
   * commons-rdf-simple's {@code Graph.stream()} is a <em>parallel</em> stream, so a forEach into a
   * plain HashSet races and loses triples intermittently.
   */
  private static Set<String> triples(Graph graph) {
    return graph.stream().map(CsvClasspathStreamingTest::render).collect(Collectors.toSet());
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
