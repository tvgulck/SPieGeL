package be.vlaanderen.omgeving.spiegel.adapter.out.csv.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.out.csv.CsvTable;
import be.vlaanderen.omgeving.spiegel.filereader.SourceLocations;
import be.vlaanderen.omgeving.spiegel.filereader.SubjectTemplates;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.io.IOException;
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

/**
 * Equivalence tests of the CSV adapter against the shared {@code spiegel-filereader} module
 * (feature 086, ADR 0114): the extraction must not change any answer. The shared location
 * resolution and rendering are compared with the adapter's own API directly, and the query answers
 * are compared across the read paths the refactor touched — indexed vs streamed, and across the
 * reload flip. The whole pre-existing suite stays green unchanged next to these tests.
 */
class CsvSharedModuleEquivalenceTest {

  private static final String TEMPLATE = "https://example.org/id/{code}";
  private static final String NS = "https://example.org/ns/";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String XSD_INTEGER = "http://www.w3.org/2001/XMLSchema#integer";

  private final RDF rdf = new SimpleRDF();
  private final UserContext user = UserContext.of("test", Set.of());
  private final Profile profile = new Profile("default");

  private static SpResource resource(String localid) {
    return new SpResource("https://example.org", "/id", localid, "document", Map.of(), null);
  }

  @Test
  void theSharedLocationResolutionMatchesTheTableApi(@TempDir Path dir) throws IOException {
    URI plain = URI.create("relative/path.csv");
    assertThat(CsvTable.filePath(plain)).isEqualTo(SourceLocations.filePath(plain, "CSV"));

    URI file = dir.resolve("source.csv").toUri();
    assertThat(CsvTable.filePath(file)).isEqualTo(SourceLocations.filePath(file, "CSV"));

    URI classpath = URI.create("classpath:/countries.csv");
    assertThat(CsvTable.filePath(classpath)).isNull();
    assertThat(SourceLocations.filePath(classpath, "CSV")).isNull();

    // An unsupported scheme is refused by both, with the same message.
    URI https = URI.create("https://example.org/source.csv");
    assertThatThrownBy(() -> CsvTable.filePath(https))
        .isInstanceOf(IOException.class)
        .hasMessage("unsupported scheme for a CSV data source: https");
    assertThatThrownBy(() -> SourceLocations.filePath(https, "CSV"))
        .isInstanceOf(IOException.class)
        .hasMessage("unsupported scheme for a CSV data source: https");
  }

  @Test
  void theSharedRenderMatchesTheRepositoryRender() {
    // Regex-special characters and an absent cell: both render paths must agree, and the absent
    // cell renders as the empty string, as the CSV policy always did.
    Map<String, String> row = Map.of("code", "a$b\\c", "name", "Belgie");
    assertThat(CsvResourceRepository.render(TEMPLATE, row))
        .isEqualTo("https://example.org/id/a$b\\c")
        .isEqualTo(
            SubjectTemplates.render(
                TEMPLATE,
                name -> {
                  String value = row.get(name);
                  return value != null ? value : "";
                }));

    Map<String, String> sparse = Map.of("name", "Belgie");
    assertThat(CsvResourceRepository.render(TEMPLATE, sparse))
        .isEqualTo("https://example.org/id/")
        .isEqualTo(
            SubjectTemplates.render(
                TEMPLATE,
                name -> {
                  String value = sparse.get(name);
                  return value != null ? value : "";
                }));
  }

  @Test
  void theSharedRenderKeepsSpecialCharactersLiteralThroughTheRepository(@TempDir Path dir)
      throws IOException {
    // $" is legal in an IRI but an illegal group reference in Matcher.appendReplacement: only the
    // quoted replacement of the shared skeleton renders it literally, on both read paths.
    Path csv = dir.resolve("special.csv");
    Files.writeString(csv, "code,name\na$b,Belgie\n");
    List<CsvColumnMapping> columns =
        List.of(new CsvColumnMapping("name", RDFS_LABEL, null, null, false));
    CsvResourceRepository indexed = new CsvResourceRepository(csv.toUri(), TEMPLATE, columns);
    CsvResourceRepository streamed =
        new CsvResourceRepository(csv.toUri(), TEMPLATE, columns, null, 0);
    assertThat(indexed.isStreaming()).isFalse();
    assertThat(streamed.isStreaming()).isTrue();

    IRI subject = rdf.createIRI("https://example.org/id/a$b");
    for (CsvResourceRepository repository : List.of(indexed, streamed)) {
      Optional<Graph> description = repository.findByResource(user, resource("a$b"), profile);
      assertThat(description).isPresent();
      assertThat(
              description
                  .get()
                  .contains(subject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Belgie")))
          .isTrue();
    }
  }

  @Test
  void aReloadFlipPreservesTheAnswers(@TempDir Path dir) throws IOException {
    Path csv = dir.resolve("growing.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\nNL,Nederland\n");
    FileTime original = Files.getLastModifiedTime(csv);
    List<CsvColumnMapping> columns =
        List.of(new CsvColumnMapping("name", RDFS_LABEL, null, null, false));
    CsvResourceRepository repository =
        new CsvResourceRepository(csv.toUri(), TEMPLATE, columns, 0, 2);
    assertThat(repository.isStreaming()).isFalse();
    Set<String> before =
        triples(repository.findByResource(user, resource("BE"), profile).orElseThrow());

    // The file grows beyond the threshold: the reload flips the source to streaming.
    Files.writeString(csv, "code,name\nBE,Belgie\nNL,Nederland\nFR,Frankrijk\n");
    Files.setLastModifiedTime(csv, FileTime.fromMillis(original.toMillis() + 10_000));

    Optional<Graph> after = repository.findByResource(user, resource("BE"), profile);
    assertThat(repository.isStreaming()).isTrue();
    assertThat(after).isPresent();
    // The extraction did not change the answer: the streamed source answers what the index did.
    assertThat(triples(after.get())).containsExactlyInAnyOrderElementsOf(before);
  }

  @Test
  void streamedAndIndexedAnswersRemainIdentical(@TempDir Path dir) throws IOException {
    Path csv = dir.resolve("compare.csv");
    Files.writeString(
        csv,
        "code,name,population,note,seeAlso\n"
            + "BE,Belgie,11700000,,https://example.org/countries/BE\n"
            + "BE,Belgium,11800000,,\n"
            + "NL,Nederland,18000000,Low lands,\n");
    List<CsvColumnMapping> columns =
        List.of(
            new CsvColumnMapping("code", NS + "code", null, null, false),
            new CsvColumnMapping("name", RDFS_LABEL, null, "nl", false),
            new CsvColumnMapping("population", NS + "population", XSD_INTEGER, null, false),
            new CsvColumnMapping("note", NS + "note", null, null, false),
            new CsvColumnMapping("seeAlso", NS + "seeAlso", null, null, true));
    CsvResourceRepository indexed = new CsvResourceRepository(csv.toUri(), TEMPLATE, columns);
    CsvResourceRepository streamed =
        new CsvResourceRepository(csv.toUri(), TEMPLATE, columns, null, 0);
    assertThat(indexed.isStreaming()).isFalse();
    assertThat(streamed.isStreaming()).isTrue();

    for (String id : List.of("BE", "NL", "XX")) {
      Optional<Graph> indexedAnswer = indexed.findByResource(user, resource(id), profile);
      Optional<Graph> streamedAnswer = streamed.findByResource(user, resource(id), profile);

      assertThat(streamedAnswer.isPresent()).isEqualTo(indexedAnswer.isPresent());
      if (indexedAnswer.isPresent()) {
        assertThat(triples(streamedAnswer.get()))
            .containsExactlyInAnyOrderElementsOf(triples(indexedAnswer.get()));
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
    return graph.stream().map(CsvSharedModuleEquivalenceTest::render).collect(Collectors.toSet());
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
