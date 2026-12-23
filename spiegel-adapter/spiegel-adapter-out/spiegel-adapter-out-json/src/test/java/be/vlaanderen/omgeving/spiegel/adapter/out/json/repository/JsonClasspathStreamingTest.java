package be.vlaanderen.omgeving.spiegel.adapter.out.json.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.out.json.JsonReaderSettings;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.net.URI;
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

/**
 * Tests of the {@code classpath:} reading of the JSON data source above the stream threshold
 * (feature 075, ADR 0103): a classpath resource beyond the threshold is spooled to a temporary file
 * once and streamed from the spool — the later phase ADR 0094 named explicitly — and answers
 * exactly what the in-memory index would. Mirrors {@code CsvClasspathStreamingTest} in the CSV
 * module, which re-streams a large {@code classpath:} resource per query instead of spooling it.
 */
class JsonClasspathStreamingTest {

  private static final URI COUNTRIES = URI.create("classpath:/countries.json");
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

  @Test
  void aClasspathResourceAboveTheThresholdIsSpooledAndStreamed() {
    JsonResourceRepository repository =
        new JsonResourceRepository(COUNTRIES, ROWS, TEMPLATE, MAPPINGS, null, STREAM);

    assertThat(repository.isStreaming()).isTrue();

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
    // The nested value at /capital/name becomes a triple; the empty note yields none.
    assertThat(graph.contains(subject, rdf.createIRI(NS + "capital"), rdf.createLiteral("Brussel")))
        .isTrue();
    assertThat(graph.size()).isEqualTo(4);

    // The last record is reachable through the spool, and an unknown id answers not found.
    assertThat(repository.findByResource(user, resource("DE"), profile)).isPresent();
    assertThat(repository.findByResource(user, resource("XX"), profile)).isEmpty();
  }

  @Test
  void aClasspathResourceAtOrBelowTheThresholdKeepsTheInMemoryIndex() {
    JsonResourceRepository repository =
        new JsonResourceRepository(COUNTRIES, ROWS, TEMPLATE, MAPPINGS, null, IN_MEMORY);

    assertThat(repository.isStreaming()).isFalse();
    assertThat(repository.findByResource(user, resource("BE"), profile)).isPresent();
  }

  @Test
  void streamedAndInMemoryClasspathAnswersAreIdentical() {
    JsonResourceRepository streamed =
        new JsonResourceRepository(COUNTRIES, ROWS, TEMPLATE, MAPPINGS, null, STREAM);
    JsonResourceRepository inMemory =
        new JsonResourceRepository(COUNTRIES, ROWS, TEMPLATE, MAPPINGS, null, IN_MEMORY);
    assertThat(streamed.isStreaming()).isTrue();
    assertThat(inMemory.isStreaming()).isFalse();

    for (String id : List.of("BE", "NL", "FR", "DE", "XX")) {
      assertSameDescription(
          streamed.findByResource(user, resource(id), profile),
          inMemory.findByResource(user, resource(id), profile));
    }
  }

  @Test
  void anUnparseableClasspathResourceAboveTheThresholdFailsTheBoot() {
    assertThatThrownBy(
            () ->
                new JsonResourceRepository(
                    URI.create("classpath:/broken.json"), ROWS, TEMPLATE, MAPPINGS, null, STREAM))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aMissingClasspathResourceFailsFastWhenStreaming() {
    assertThatThrownBy(
            () ->
                new JsonResourceRepository(
                    URI.create("classpath:/does-not-exist.json"),
                    ROWS,
                    TEMPLATE,
                    MAPPINGS,
                    null,
                    STREAM))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void reloadOnAClasspathLocationStillFailsFastWhenStreaming() {
    // Spooling makes a classpath: resource seekable, but reload stays refused (ADR 0077).
    assertThatThrownBy(
            () -> new JsonResourceRepository(COUNTRIES, ROWS, TEMPLATE, MAPPINGS, 1, STREAM))
        .isInstanceOf(SourceException.class);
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
}
