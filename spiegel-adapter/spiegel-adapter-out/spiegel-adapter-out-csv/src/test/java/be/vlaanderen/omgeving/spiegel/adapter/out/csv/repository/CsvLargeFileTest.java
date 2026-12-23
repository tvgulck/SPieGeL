package be.vlaanderen.omgeving.spiegel.adapter.out.csv.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.out.csv.CsvTable;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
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
 * Tests of the large-file reading of the CSV data source (feature 065, FR-DS-02, phase 3): a large
 * generated CSV is streamed instead of materialised, a streamed source answers exactly what the
 * in-memory index would, and the error handling fails fast at boot and loudly on query.
 */
class CsvLargeFileTest {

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

  @Test
  void aLargeGeneratedFileIsStreamedAndStillAnswersQueries(@TempDir Path dir) throws IOException {
    int unique = CsvTable.DEFAULT_MAX_IN_MEMORY_ROWS + 1_000;
    StringBuilder content = new StringBuilder("code,name,population,note\n");
    // Two rows that render the same subject, one near the start and one at the very end.
    content.append("DUP,First dup,1,\n");
    for (int i = 0; i < unique; i++) {
      content.append("C").append(i).append(",Name ").append(i).append(',').append(i).append(",\n");
    }
    content.append("DUP,Second dup,2,\n");
    Path csv = dir.resolve("large.csv");
    Files.writeString(csv, content.toString());

    CsvResourceRepository repository = new CsvResourceRepository(csv.toUri(), TEMPLATE, COLUMNS);

    // Above the default threshold the file is not held in memory.
    assertThat(repository.isStreaming()).isTrue();

    Optional<Graph> first = repository.findByResource(user, resource("C0"), profile);
    assertThat(first).isPresent();
    IRI firstSubject = rdf.createIRI("https://example.org/id/C0");
    assertThat(
            first.get().contains(firstSubject, rdf.createIRI(NS + "code"), rdf.createLiteral("C0")))
        .isTrue();
    assertThat(
            first
                .get()
                .contains(
                    firstSubject, rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Name 0", "nl")))
        .isTrue();
    assertThat(
            first
                .get()
                .contains(
                    firstSubject,
                    rdf.createIRI(NS + "population"),
                    rdf.createLiteral("0", rdf.createIRI(XSD_INTEGER))))
        .isTrue();
    // The empty note cell produces no triple.
    assertThat(first.get().size()).isEqualTo(3);

    // The stream reaches the last row of the file.
    String last = "C" + (unique - 1);
    Optional<Graph> lastRow = repository.findByResource(user, resource(last), profile);
    assertThat(lastRow).isPresent();
    assertThat(
            lastRow
                .get()
                .contains(
                    rdf.createIRI("https://example.org/id/" + last),
                    rdf.createIRI(RDFS_LABEL),
                    rdf.createLiteral("Name " + (unique - 1), "nl")))
        .isTrue();

    // Rows that render the same subject merge, wherever they sit in the file.
    Optional<Graph> merged = repository.findByResource(user, resource("DUP"), profile);
    assertThat(merged).isPresent();
    IRI dupSubject = rdf.createIRI("https://example.org/id/DUP");
    IRI label = rdf.createIRI(RDFS_LABEL);
    assertThat(merged.get().contains(dupSubject, label, rdf.createLiteral("First dup", "nl")))
        .isTrue();
    assertThat(merged.get().contains(dupSubject, label, rdf.createLiteral("Second dup", "nl")))
        .isTrue();
    assertThat(merged.get().size()).isEqualTo(5);

    assertThat(repository.findByResource(user, resource("NOPE"), profile)).isEmpty();
  }

  @Test
  void aSmallFileKeepsTheInMemoryIndex() {
    CsvResourceRepository repository =
        new CsvResourceRepository(URI.create("classpath:/countries.csv"), TEMPLATE, COLUMNS);

    assertThat(repository.isStreaming()).isFalse();
  }

  @Test
  void streamedAndIndexedAnswersAreIdentical(@TempDir Path dir) throws IOException {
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
        // Order-insensitive: AssertJ compares iterables in iteration order on isEqualTo.
        assertThat(triples(streamedAnswer.get()))
            .containsExactlyInAnyOrderElementsOf(triples(indexedAnswer.get()));
      }
    }
  }

  @Test
  void theThresholdBoundaryIsExact(@TempDir Path dir) throws IOException {
    Path two = dir.resolve("two.csv");
    Files.writeString(two, "code,name\nBE,Belgie\nNL,Nederland\n");
    Path three = dir.resolve("three.csv");
    Files.writeString(three, "code,name\nBE,Belgie\nNL,Nederland\nFR,Frankrijk\n");
    List<CsvColumnMapping> columns =
        List.of(new CsvColumnMapping("name", RDFS_LABEL, null, null, false));

    assertThat(new CsvResourceRepository(two.toUri(), TEMPLATE, columns, null, 2).isStreaming())
        .isFalse();
    assertThat(new CsvResourceRepository(three.toUri(), TEMPLATE, columns, null, 2).isStreaming())
        .isTrue();
  }

  @Test
  void aStreamedSourceReadsTheCurrentFileOnEveryQuery(@TempDir Path dir) throws IOException {
    Path csv = dir.resolve("streamed.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    CsvResourceRepository repository =
        new CsvResourceRepository(
            csv.toUri(),
            TEMPLATE,
            List.of(new CsvColumnMapping("name", RDFS_LABEL, null, null, false)),
            null,
            0);
    assertThat(repository.isStreaming()).isTrue();

    // No reload configured: an indexed source would keep serving the boot content, a streamed
    // source never held it — the query re-reads the file.
    Files.writeString(csv, "code,name\nBE,Belgium\n");

    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);
    assertThat(description).isPresent();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    IRI label = rdf.createIRI(RDFS_LABEL);
    assertThat(description.get().contains(subject, label, rdf.createLiteral("Belgium"))).isTrue();
    assertThat(description.get().contains(subject, label, rdf.createLiteral("Belgie"))).isFalse();
  }

  @Test
  void aStreamedSourceIsNotThrottledByReloadSeconds(@TempDir Path dir) throws IOException {
    Path csv = dir.resolve("throttled.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    FileTime original = Files.getLastModifiedTime(csv);
    CsvResourceRepository repository =
        new CsvResourceRepository(
            csv.toUri(),
            TEMPLATE,
            List.of(new CsvColumnMapping("name", RDFS_LABEL, null, null, false)),
            3600,
            0);
    assertThat(repository.isStreaming()).isTrue();

    Files.writeString(csv, "code,name\nBE,Belgium\n");
    Files.setLastModifiedTime(csv, FileTime.fromMillis(original.toMillis() + 10_000));

    // The reload check interval has not elapsed, but a streamed query reads the file anyway.
    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);
    assertThat(description).isPresent();
    assertThat(
            description
                .get()
                .contains(
                    rdf.createIRI("https://example.org/id/BE"),
                    rdf.createIRI(RDFS_LABEL),
                    rdf.createLiteral("Belgium")))
        .isTrue();
  }

  @Test
  void aReloadCanFlipAnIndexedSourceToStreaming(@TempDir Path dir) throws IOException {
    Path csv = dir.resolve("growing.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\nNL,Nederland\n");
    FileTime original = Files.getLastModifiedTime(csv);
    List<CsvColumnMapping> columns =
        List.of(new CsvColumnMapping("name", RDFS_LABEL, null, null, false));
    CsvResourceRepository repository =
        new CsvResourceRepository(csv.toUri(), TEMPLATE, columns, 0, 2);
    assertThat(repository.isStreaming()).isFalse();

    // The file grows beyond the threshold: the reload re-reads it and flips to streaming.
    Files.writeString(csv, "code,name\nBE,Belgium\nNL,Nederland\nFR,Frankrijk\n");
    Files.setLastModifiedTime(csv, FileTime.fromMillis(original.toMillis() + 10_000));

    Optional<Graph> newRow = repository.findByResource(user, resource("FR"), profile);
    assertThat(newRow).isPresent();
    assertThat(repository.isStreaming()).isTrue();
    Optional<Graph> edited = repository.findByResource(user, resource("BE"), profile);
    assertThat(edited).isPresent();
    assertThat(
            edited
                .get()
                .contains(
                    rdf.createIRI("https://example.org/id/BE"),
                    rdf.createIRI(RDFS_LABEL),
                    rdf.createLiteral("Belgium")))
        .isTrue();
  }

  @Test
  void aFlippedSourceStaysStreamingWhenTheFileShrinksAgain(@TempDir Path dir) throws IOException {
    // The converged reload rule of feature 075 (ADR 0103), mirrored in
    // JsonResourceRepositoryStreamingTest: once streaming, a source stays streaming until reboot.
    Path csv = dir.resolve("shrinking.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\nNL,Nederland\n");
    FileTime original = Files.getLastModifiedTime(csv);
    List<CsvColumnMapping> columns =
        List.of(new CsvColumnMapping("name", RDFS_LABEL, null, null, false));
    CsvResourceRepository repository =
        new CsvResourceRepository(csv.toUri(), TEMPLATE, columns, 0, 2);
    assertThat(repository.isStreaming()).isFalse();

    // Grow beyond the threshold: the reload flips the source to streaming.
    Files.writeString(csv, "code,name\nBE,Belgium\nNL,Nederland\nFR,Frankrijk\n");
    Files.setLastModifiedTime(csv, FileTime.fromMillis(original.toMillis() + 10_000));
    assertThat(repository.findByResource(user, resource("FR"), profile)).isPresent();
    assertThat(repository.isStreaming()).isTrue();

    // Shrink below the threshold again: the mode never flips back, and the streamed query reads
    // the current file.
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    Files.setLastModifiedTime(csv, FileTime.fromMillis(original.toMillis() + 20_000));

    assertThat(repository.isStreaming()).isTrue();
    Optional<Graph> description = repository.findByResource(user, resource("BE"), profile);
    assertThat(description).isPresent();
    assertThat(
            description
                .get()
                .contains(
                    rdf.createIRI("https://example.org/id/BE"),
                    rdf.createIRI(RDFS_LABEL),
                    rdf.createLiteral("Belgie")))
        .isTrue();
    // The removed row is gone from the streamed answers.
    assertThat(repository.findByResource(user, resource("NL"), profile)).isEmpty();
  }

  @Test
  void anUnparseableFileBeyondTheThresholdStillFailsTheBoot(@TempDir Path dir) throws IOException {
    StringBuilder content = new StringBuilder("code,name\nBE,Belgie\n");
    for (int i = 0; i < 10; i++) {
      content.append("C").append(i).append(",Name ").append(i).append('\n');
    }
    content.append("XX,\"unclosed\n");
    Path csv = dir.resolve("broken-large.csv");
    Files.writeString(csv, content.toString());

    assertThatThrownBy(
            () ->
                new CsvResourceRepository(
                    csv.toUri(),
                    TEMPLATE,
                    List.of(new CsvColumnMapping("name", RDFS_LABEL, null, null, false)),
                    null,
                    1))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void anUnknownTemplateColumnFailsFastWhenStreaming(@TempDir Path dir) throws IOException {
    Path csv = dir.resolve("unknown-column.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");

    assertThatThrownBy(
            () ->
                new CsvResourceRepository(
                    csv.toUri(),
                    "https://example.org/id/{unknown}",
                    List.of(new CsvColumnMapping("name", RDFS_LABEL, null, null, false)),
                    null,
                    0))
        .isInstanceOf(SourceException.class)
        .hasMessageContaining("unknown");
  }

  @Test
  void aNegativeThresholdFailsFast() {
    assertThatThrownBy(
            () ->
                new CsvResourceRepository(
                    URI.create("classpath:/countries.csv"), TEMPLATE, COLUMNS, null, -1))
        .isInstanceOf(SourceException.class)
        .hasMessageContaining("negative");
  }

  @Test
  void aDeletedFileFailsTheQueryWhenStreaming(@TempDir Path dir) throws IOException {
    Path csv = dir.resolve("deleted.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    CsvResourceRepository repository =
        new CsvResourceRepository(
            csv.toUri(),
            TEMPLATE,
            List.of(new CsvColumnMapping("name", RDFS_LABEL, null, null, false)),
            null,
            0);
    Files.delete(csv);

    assertThatThrownBy(() -> repository.findByResource(user, resource("BE"), profile))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void anUnparseableFileFailsTheQueryWhenStreaming(@TempDir Path dir) throws IOException {
    Path csv = dir.resolve("broken-later.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    CsvResourceRepository repository =
        new CsvResourceRepository(
            csv.toUri(),
            TEMPLATE,
            List.of(new CsvColumnMapping("name", RDFS_LABEL, null, null, false)),
            null,
            0);

    Files.writeString(csv, "code,name\nBE,\"Belgie\n");

    assertThatThrownBy(() -> repository.findByResource(user, resource("BE"), profile))
        .isInstanceOf(SourceException.class);
  }

  /**
   * The triples of a graph as comparable strings, independent of the Graph implementation.
   * Collected with a {@link java.util.stream.Collectors} combiner, not a forEach into a shared set:
   * commons-rdf-simple's {@code Graph.stream()} is a <em>parallel</em> stream, so a forEach into a
   * plain HashSet races and loses triples intermittently.
   */
  private static Set<String> triples(Graph graph) {
    return graph.stream().map(CsvLargeFileTest::render).collect(Collectors.toSet());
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
