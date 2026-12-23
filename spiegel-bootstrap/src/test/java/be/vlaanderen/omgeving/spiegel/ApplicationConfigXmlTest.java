package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.out.xml.repository.XmlResourceRepository;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.config.DataSourceProperties;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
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
 * Wiring test of the {@code xml} data source (feature 057, FR-DS-02, phase 1; feature 080, phase
 * 2): the per-kind construction of {@link ApplicationConfig#repositoryOf} (feature 073, ADR 0101)
 * builds the XML adapter's repository from the YAML mapping of an {@code xml} data source, and it
 * answers resource queries against the file. The routing of an endpoint to that repository is
 * pinned by {@link ApplicationConfigRoutingTest}.
 */
class ApplicationConfigXmlTest {

  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String OWL_SAMEAS = "http://www.w3.org/2002/07/owl#sameAs";

  private final RDF rdf = new SimpleRDF();

  @Test
  void xmlDataSourceYieldsTheXmlRepository(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("countries.xml");
    Files.writeString(
        xml, "<countries><country><code>BE</code><name>Belgie</name></country></countries>");
    DataSourceProperties.XmlMapping mapping =
        new DataSourceProperties.XmlMapping(
            "/countries/country",
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.XPathMapping(
                    "code", "https://example.org/ns/code", null, null),
                new DataSourceProperties.XPathMapping("name", RDFS_LABEL, null, "nl")));
    DataSourceProperties dataSource =
        new DataSourceProperties(
            "xml",
            xml.toUri(),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            mapping,
            null,
            null,
            null,
            null);

    ResourceRepository repository =
        ApplicationConfig.repositoryOf(
            dataSource, (resource, profile) -> List.of(), key -> Optional.empty(), null);

    assertThat(repository).isInstanceOf(XmlResourceRepository.class);
    Optional<Graph> description =
        repository.findByResource(
            UserContext.of("test", Set.of()),
            new SpResource("https://example.org", "/id", "BE", "document", Map.of(), null),
            new Profile("default"));
    assertThat(description).isPresent();
    assertThat(description.get().size()).isEqualTo(2);
  }

  @Test
  void anIriMappingIsWiredThrough(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("iri.xml");
    Files.writeString(
        xml,
        "<countries><country><code>BE</code>"
            + "<same-as>https://example.org/id/NL</same-as>"
            + "</country></countries>");
    DataSourceProperties.XmlMapping mapping =
        new DataSourceProperties.XmlMapping(
            "/countries/country",
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.XPathMapping("same-as", OWL_SAMEAS, null, null, true)));
    DataSourceProperties dataSource =
        new DataSourceProperties(
            "xml",
            xml.toUri(),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            mapping,
            null,
            null,
            null,
            null);

    ResourceRepository repository =
        ApplicationConfig.repositoryOf(
            dataSource, (resource, profile) -> List.of(), key -> Optional.empty(), null);

    assertThat(repository).isInstanceOf(XmlResourceRepository.class);
    Optional<Graph> description =
        repository.findByResource(
            UserContext.of("test", Set.of()),
            new SpResource("https://example.org", "/id", "BE", "document", Map.of(), null),
            new Profile("default"));
    assertThat(description).isPresent();
    IRI subject = rdf.createIRI("https://example.org/id/BE");
    // The object is an IRI resource, not a literal.
    assertThat(
            description
                .get()
                .contains(
                    subject, rdf.createIRI(OWL_SAMEAS), rdf.createIRI("https://example.org/id/NL")))
        .isTrue();
    assertThat(description.get().size()).isEqualTo(1);
  }

  @Test
  void aMaxInMemoryRowsIsWiredThrough(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("streamed.xml");
    Files.writeString(
        xml,
        "<countries><country><code>BE</code><name>Belgie</name></country>"
            + "<country><code>NL</code><name>Nederland</name></country></countries>");
    DataSourceProperties.XmlMapping mapping =
        new DataSourceProperties.XmlMapping(
            "/countries/country",
            "https://example.org/id/{code}",
            List.of(new DataSourceProperties.XPathMapping("name", RDFS_LABEL, null, null)),
            0);
    DataSourceProperties dataSource =
        new DataSourceProperties(
            "xml",
            xml.toUri(),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            mapping,
            null,
            null,
            null,
            null);

    ResourceRepository repository =
        ApplicationConfig.repositoryOf(
            dataSource, (resource, profile) -> List.of(), key -> Optional.empty(), null);

    // A threshold of 0 always streams: the repository holds no in-memory index, yet it answers.
    assertThat(repository).isInstanceOf(XmlResourceRepository.class);
    assertThat(((XmlResourceRepository) repository).isStreaming()).isTrue();
    Optional<Graph> description =
        repository.findByResource(
            UserContext.of("test", Set.of()),
            new SpResource("https://example.org", "/id", "NL", "document", Map.of(), null),
            new Profile("default"));
    assertThat(description).isPresent();
    assertThat(
            description
                .get()
                .contains(
                    rdf.createIRI("https://example.org/id/NL"),
                    rdf.createIRI(RDFS_LABEL),
                    rdf.createLiteral("Nederland")))
        .isTrue();
  }
}
