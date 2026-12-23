package be.vlaanderen.omgeving.spiegel.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

/**
 * Unit tests of {@link ExampleQueries} (FR-SPARQL-04, feature 034): how an example's query text is
 * loaded from its {@code .rq} file, and which examples the build-time verification selects for a
 * given configuration. These tests always run; running the selected examples against a live store
 * is opt-in in {@link ExampleQueriesVerificationTest}.
 */
class ExampleQueriesTest {

  @Test
  void loadQueryReadsTheRqFileFromTheClasspath() {
    assertThat(ExampleQueries.loadQuery("classpath:/examples/count-resources.rq"))
        .contains("SELECT")
        .contains("COUNT(DISTINCT ?resource)");
  }

  @Test
  void loadQueryStripsTheClasspathPrefixAndLeadingSlashes() {
    assertThat(ExampleQueries.loadQuery("classpath:/examples/count-resources.rq"))
        .isEqualTo(ExampleQueries.loadQuery("examples/count-resources.rq"))
        .isEqualTo(ExampleQueries.loadQuery("/examples/count-resources.rq"));
  }

  @Test
  void loadQueryFailsForAMissingFile() {
    assertThatThrownBy(() -> ExampleQueries.loadQuery("classpath:/examples/does-not-exist.rq"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("does-not-exist.rq");
  }

  @Test
  void selectPicksEveryExampleOfEveryTenantWithASparqlDefaultDataSource() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.data-sources.store.kind", "sparql")
            .withProperty("spiegel.data-sources.store.url", "https://data.example.org/sparql")
            .withProperty("spiegel.data-sources.store.timeout", "5s")
            .withProperty("spiegel.tenants.one.base", "https://one.example.org")
            .withProperty("spiegel.tenants.one.default-data-source", "store")
            .withProperty("spiegel.tenants.one.examples[0].name", "Count resources")
            .withProperty(
                "spiegel.tenants.one.examples[0].file", "classpath:/examples/count-resources.rq")
            .withProperty("spiegel.tenants.two.base", "https://two.example.org")
            .withProperty("spiegel.tenants.two.default-data-source", "store")
            .withProperty("spiegel.tenants.two.examples[0].name", "DCAT catalogues")
            .withProperty(
                "spiegel.tenants.two.examples[0].file", "classpath:/examples/dcat-catalogues.rq");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();

    List<ExampleQueries.SelectedExample> selected = ExampleQueries.select(properties);

    assertThat(selected).hasSize(2);
    assertThat(selected)
        .extracting(ExampleQueries.SelectedExample::tenant)
        .containsExactlyInAnyOrder("one", "two");
    ExampleQueries.SelectedExample count = exampleOf(selected, "one");
    assertThat(count.example()).isEqualTo("Count resources");
    assertThat(count.query()).contains("COUNT(DISTINCT ?resource)");
    assertThat(count.dataSource().url()).isEqualTo(URI.create("https://data.example.org/sparql"));
    assertThat(count.dataSource().timeout()).isEqualTo(Duration.ofSeconds(5));
    assertThat(exampleOf(selected, "two").example()).isEqualTo("DCAT catalogues");
    assertThat(exampleOf(selected, "two").query()).contains("dcat#Catalog");
  }

  @Test
  void selectSkipsTenantsWithoutExamplesOrWithoutASparqlDefaultDataSource() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.data-sources.store.kind", "sparql")
            .withProperty("spiegel.data-sources.store.url", "https://data.example.org/sparql")
            .withProperty("spiegel.data-sources.other.kind", "virtuoso")
            .withProperty("spiegel.data-sources.other.url", "https://data.example.org/other")
            // a tenant without examples
            .withProperty("spiegel.tenants.no-examples.base", "https://no-examples.example.org")
            .withProperty("spiegel.tenants.no-examples.default-data-source", "store")
            // a tenant with examples but no default data source
            .withProperty("spiegel.tenants.no-default.base", "https://no-default.example.org")
            .withProperty("spiegel.tenants.no-default.examples[0].name", "Count")
            .withProperty(
                "spiegel.tenants.no-default.examples[0].file",
                "classpath:/examples/count-resources.rq")
            // a tenant whose default data source is not a SPARQL data source
            .withProperty("spiegel.tenants.non-sparql.base", "https://non-sparql.example.org")
            .withProperty("spiegel.tenants.non-sparql.default-data-source", "other")
            .withProperty("spiegel.tenants.non-sparql.examples[0].name", "Count")
            .withProperty(
                "spiegel.tenants.non-sparql.examples[0].file",
                "classpath:/examples/count-resources.rq")
            // a tenant whose default data source is not configured
            .withProperty("spiegel.tenants.unknown.base", "https://unknown.example.org")
            .withProperty("spiegel.tenants.unknown.default-data-source", "missing")
            .withProperty("spiegel.tenants.unknown.examples[0].name", "Count")
            .withProperty(
                "spiegel.tenants.unknown.examples[0].file",
                "classpath:/examples/count-resources.rq");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();

    assertThat(ExampleQueries.select(properties)).isEmpty();
  }

  @Test
  void selectIsEmptyWithoutAnyConfiguration() {
    assertThat(ExampleQueries.select(new SpiegelProperties(null, null, null, null, null)))
        .isEmpty();
  }

  @Test
  void selectFailsWhenAnExampleFileIsMissing() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.data-sources.store.kind", "sparql")
            .withProperty("spiegel.data-sources.store.url", "https://data.example.org/sparql")
            .withProperty("spiegel.tenants.one.base", "https://one.example.org")
            .withProperty("spiegel.tenants.one.default-data-source", "store")
            .withProperty("spiegel.tenants.one.examples[0].name", "Broken")
            .withProperty(
                "spiegel.tenants.one.examples[0].file", "classpath:/examples/does-not-exist.rq");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();

    assertThatThrownBy(() -> ExampleQueries.select(properties))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("does-not-exist.rq");
  }

  private static ExampleQueries.SelectedExample exampleOf(
      List<ExampleQueries.SelectedExample> selected, String tenant) {
    return selected.stream()
        .filter(example -> example.tenant().equals(tenant))
        .findFirst()
        .orElseThrow();
  }
}
