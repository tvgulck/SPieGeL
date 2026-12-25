package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.FilterSortConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.config.EndpointProperties;
import be.vlaanderen.omgeving.spiegel.config.FilterProperties;
import be.vlaanderen.omgeving.spiegel.config.FilterSortProperties;
import be.vlaanderen.omgeving.spiegel.config.SortProperties;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import be.vlaanderen.omgeving.spiegel.config.TenantProperties;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Tests for the bootstrap mapping of a query collection's {@code filter-sort} group (FR-EP-06,
 * feature 087, ADR 0115): {@link ApplicationConfig} maps the YAML {@link FilterSortProperties} to
 * the web adapter's {@link FilterSortConfiguration}, appended at the END of {@link
 * EndpointConfiguration} per the insertion-position rule; an endpoint without the group maps to
 * {@code null}.
 */
class ApplicationConfigFilterSortTest {

  private static final String QUERY =
      "CONSTRUCT { ?collection <http://www.w3.org/ns/hydra/core#member> ?member } WHERE { ?member"
          + " a <http://www.w3.org/2004/02/skos/core#Concept> }";

  private static EndpointConfiguration mapEndpoint(EndpointProperties endpoint) {
    TenantProperties tenant =
        new TenantProperties(
            URI.create("https://data.example.org"),
            null,
            "store",
            Map.of("c", endpoint),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    SpiegelProperties properties =
        new SpiegelProperties(Map.of(), Map.of("example", tenant), List.of(), null, null);
    WebAdapterConfiguration configuration =
        new ApplicationConfig(properties).webAdapterConfiguration();
    return configuration.tenants().get(0).endpoints().get(0);
  }

  private static EndpointProperties queryCollection(FilterSortProperties filterSort) {
    return new EndpointProperties(
        EndpointProperties.Kind.COLLECTION,
        "/collection/all",
        null,
        null,
        null,
        null,
        null,
        null,
        QUERY,
        null,
        filterSort,
        null,
        null);
  }

  @Test
  void theFilterSortGroupIsMappedToTheWebAdapterConfiguration() {
    EndpointConfiguration endpoint =
        mapEndpoint(
            queryCollection(
                new FilterSortProperties(
                    Map.of(
                        "year", new FilterProperties("year", "integer", null),
                        "substance", new FilterProperties("substance", "iri", null)),
                    Map.of(
                        "date", new SortProperties("date", "desc", null),
                        "label", new SortProperties("label", null, null)),
                    "date",
                    false)));

    FilterSortConfiguration filterSort = endpoint.filterSort();
    assertThat(filterSort).isNotNull();
    assertThat(filterSort.filters()).containsOnlyKeys("year", "substance");
    assertThat(filterSort.filters().get("year").variable()).isEqualTo("year");
    assertThat(filterSort.filters().get("year").datatype()).isEqualTo("integer");
    assertThat(filterSort.filters().get("substance").datatype()).isEqualTo("iri");
    assertThat(filterSort.sorts()).containsOnlyKeys("date", "label");
    assertThat(filterSort.sorts().get("date").variable()).isEqualTo("date");
    assertThat(filterSort.sorts().get("date").direction()).isEqualTo("desc");
    // The omitted direction defaults to asc at the mapping.
    assertThat(filterSort.sorts().get("label").direction()).isEqualTo("asc");
    assertThat(filterSort.defaultSort()).isEqualTo("date");
    // Feature 098 (ADR 0126): search disabled and no labels map as such.
    assertThat(filterSort.searchEnabled()).isFalse();
    assertThat(filterSort.filters().get("year").label()).isNull();
    assertThat(filterSort.sorts().get("date").label()).isNull();
    // The rest of the endpoint mapping is unchanged.
    assertThat(endpoint.query()).isEqualTo(QUERY);
    assertThat(endpoint.describes()).isEqualTo(EndpointConfiguration.DESCRIBES_RESOURCE);
  }

  @Test
  void anEndpointWithoutFilterSortMapsToNull() {
    EndpointConfiguration endpoint = mapEndpoint(queryCollection(null));
    assertThat(endpoint.filterSort()).isNull();
  }

  @Test
  void anOmittedDatatypeDefaultsToString() {
    EndpointConfiguration endpoint =
        mapEndpoint(
            queryCollection(
                new FilterSortProperties(
                    Map.of("label", new FilterProperties("label", null, null)),
                    Map.of(),
                    null,
                    false)));
    assertThat(endpoint.filterSort().filters().get("label").datatype()).isEqualTo("string");
  }

  @Test
  void theSearchEnabledFlagAndTheLabelsAreMapped() {
    // Feature 098 (ADR 0126): search-enabled and the optional single-string labels are appended at
    // the END of the records and mapped through to the web adapter's configuration.
    EndpointConfiguration endpoint =
        mapEndpoint(
            queryCollection(
                new FilterSortProperties(
                    Map.of("year", new FilterProperties("year", "integer", "Jaar")),
                    Map.of("date", new SortProperties("date", "desc", "Datum")),
                    "date",
                    true)));

    FilterSortConfiguration filterSort = endpoint.filterSort();
    assertThat(filterSort.searchEnabled()).isTrue();
    assertThat(filterSort.filters().get("year").label()).isEqualTo("Jaar");
    assertThat(filterSort.sorts().get("date").label()).isEqualTo("Datum");
  }

  @Test
  void aBlankLabelIsMappedAsAbsent() {
    // Feature 098: a blank label counts as no label, so the form falls back to the technical name.
    EndpointConfiguration endpoint =
        mapEndpoint(
            queryCollection(
                new FilterSortProperties(
                    Map.of("year", new FilterProperties("year", "integer", "  ")),
                    Map.of(),
                    null,
                    false)));
    assertThat(endpoint.filterSort().filters().get("year").label()).isNull();
  }
}
