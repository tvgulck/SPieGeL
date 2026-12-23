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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Wiring test of the {@code xml} data source (feature 057, FR-DS-02, phase 1): the per-kind
 * construction of {@link ApplicationConfig#repositoryOf} (feature 073, ADR 0101) builds the XML
 * adapter's repository from the YAML mapping of an {@code xml} data source, and it answers resource
 * queries against the file. The routing of an endpoint to that repository is pinned by {@link
 * ApplicationConfigRoutingTest}.
 */
class ApplicationConfigXmlTest {

  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";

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
}
