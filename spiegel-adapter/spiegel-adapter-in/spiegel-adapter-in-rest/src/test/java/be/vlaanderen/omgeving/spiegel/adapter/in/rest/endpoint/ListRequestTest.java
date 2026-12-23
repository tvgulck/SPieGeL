package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.FilterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.FilterSortConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.SortConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidRequestException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Unit tests for {@link ListRequest} (ADR 0015, decision 3; feature 041; feature 087, ADR 0115):
 * the {@code ofQueryCollection} factory parses the {@code _filter.*}, {@code _sort}, {@code
 * _search} and {@code _page} parameters of a query collection against the endpoint's {@code
 * filter-sort} configuration, refuses invalid input with {@link InvalidRequestException} before any
 * query runs, and renders the canonical query string that the pagination links, format alternates,
 * {@code Content-Location}, {@code Link} headers and the cache key carry.
 */
class ListRequestTest {

  private static final String QUERY = "CONSTRUCT { ?collection ?p ?o } WHERE { ?s ?p ?o }";

  /** A query collection endpoint with two filters and two sorts (feature 087). */
  private static EndpointConfiguration endpoint(FilterSortConfiguration filterSort) {
    return new EndpointConfiguration(
        EndpointConfiguration.Kind.COLLECTION,
        "/collection/emissions",
        null,
        0,
        null,
        List.of(),
        "default",
        null,
        QUERY,
        EndpointConfiguration.DESCRIBES_RESOURCE,
        filterSort);
  }

  private static FilterSortConfiguration filterSort() {
    return new FilterSortConfiguration(
        Map.of(
            "year", new FilterConfiguration("year", "integer"),
            "substance", new FilterConfiguration("substance", "iri"),
            "label", new FilterConfiguration("label", "string")),
        Map.of(
            "date", new SortConfiguration("date", "desc"),
            "label", new SortConfiguration("label", "asc")),
        "date");
  }

  private static MockHttpServletRequest request() {
    return new MockHttpServletRequest("GET", "/collection/emissions");
  }

  @Test
  void ofQueryCollectionParsesFilterSortSearchAndPage() {
    MockHttpServletRequest request = request();
    request.setParameter("_filter.year", "2024");
    request.setParameter("_sort", "-date");
    request.setParameter("_search", "benzeen");
    request.setParameter("_page", "2");

    ListRequest list = ListRequest.ofQueryCollection(request, endpoint(filterSort()));

    assertThat(list.page()).isEqualTo(2);
    assertThat(list.search()).isEqualTo("benzeen");
    assertThat(list.sort()).isEqualTo("-date");
    assertThat(list.filters()).containsExactlyEntriesOf(Map.of("year", "2024"));
    assertThat(list.property()).isNull();
    assertThat(list.inverse()).isNull();
  }

  @Test
  void anUnknownFilterNameIsRefused() {
    MockHttpServletRequest request = request();
    request.setParameter("_filter.unknown", "2024");
    assertThatThrownBy(() -> ListRequest.ofQueryCollection(request, endpoint(filterSort())))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("Unknown filter 'unknown'");
  }

  @Test
  void anUnknownSortNameIsRefused() {
    MockHttpServletRequest request = request();
    request.setParameter("_sort", "unknown");
    assertThatThrownBy(() -> ListRequest.ofQueryCollection(request, endpoint(filterSort())))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("Unknown sort 'unknown'");
  }

  @Test
  void aFilterOnAnEndpointWithoutFilterSortIsRefused() {
    // AC-4.3: the reserved namespace is strict on an endpoint that configures none.
    MockHttpServletRequest request = request();
    request.setParameter("_filter.year", "2024");
    assertThatThrownBy(() -> ListRequest.ofQueryCollection(request, endpoint(null)))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void aSortOnAnEndpointWithoutFilterSortIsRefused() {
    MockHttpServletRequest request = request();
    request.setParameter("_sort", "date");
    assertThatThrownBy(() -> ListRequest.ofQueryCollection(request, endpoint(null)))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void aSortOnAnEndpointWithoutSortsIsRefused() {
    FilterSortConfiguration filtersOnly =
        new FilterSortConfiguration(
            Map.of("year", new FilterConfiguration("year", "integer")), Map.of(), null);
    MockHttpServletRequest request = request();
    request.setParameter("_sort", "date");
    assertThatThrownBy(() -> ListRequest.ofQueryCollection(request, endpoint(filtersOnly)))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("Unknown sort 'date'");
  }

  @Test
  void aRepeatedFilterIsRefused() {
    // AC-4.2: multi-value filters are a non-goal; a repeated _filter.<name> answers 400.
    MockHttpServletRequest request = request();
    request.addParameter("_filter.year", "2024");
    request.addParameter("_filter.year", "2025");
    assertThatThrownBy(() -> ListRequest.ofQueryCollection(request, endpoint(filterSort())))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("must not be repeated");
  }

  @Test
  void anIntegerFilterValueThatIsNotANumberIsRefused() {
    MockHttpServletRequest request = request();
    request.setParameter("_filter.year", "twintig");
    assertThatThrownBy(() -> ListRequest.ofQueryCollection(request, endpoint(filterSort())))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("must be an integer");
  }

  @Test
  void aDateFilterValueThatIsNotAnIsoLocalDateIsRefused() {
    FilterSortConfiguration withDate =
        new FilterSortConfiguration(
            Map.of("from", new FilterConfiguration("from", "date")), Map.of(), null);
    MockHttpServletRequest request = request();
    request.setParameter("_filter.from", "32-01-2024");
    assertThatThrownBy(() -> ListRequest.ofQueryCollection(request, endpoint(withDate)))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("ISO local date");
  }

  @Test
  void anIriFilterValueThatIsNeitherPrefixedNorAbsoluteIsRefused() {
    MockHttpServletRequest request = request();
    request.setParameter("_filter.substance", "not a iri");
    assertThatThrownBy(() -> ListRequest.ofQueryCollection(request, endpoint(filterSort())))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("prefixed name or an absolute IRI");
  }

  @Test
  void aBlankFilterValueMeansTheFilterIsAbsent() {
    // AC-1.4: like a blank _search.
    MockHttpServletRequest request = request();
    request.setParameter("_filter.year", "  ");
    ListRequest list = ListRequest.ofQueryCollection(request, endpoint(filterSort()));
    assertThat(list.filters()).isEmpty();
  }

  @Test
  void aBlankSearchMeansNoSearch() {
    MockHttpServletRequest request = request();
    request.setParameter("_search", "  ");
    ListRequest list = ListRequest.ofQueryCollection(request, endpoint(filterSort()));
    assertThat(list.search()).isNull();
  }

  @Test
  void anAbsentSortAppliesTheConfiguredDefault() {
    // AC-2.3: the default-sort applies so an effective sort always exists for ?sort.
    ListRequest list = ListRequest.ofQueryCollection(request(), endpoint(filterSort()));
    assertThat(list.sort()).isEqualTo("date");
  }

  @Test
  void anAbsentSortOnAnEndpointWithoutSortsLeavesNoSort() {
    FilterSortConfiguration filtersOnly =
        new FilterSortConfiguration(
            Map.of("year", new FilterConfiguration("year", "integer")), Map.of(), null);
    ListRequest list = ListRequest.ofQueryCollection(request(), endpoint(filtersOnly));
    assertThat(list.sort()).isNull();
  }

  @Test
  void aBlankSortAppliesTheConfiguredDefault() {
    MockHttpServletRequest request = request();
    request.setParameter("_sort", " ");
    ListRequest list = ListRequest.ofQueryCollection(request, endpoint(filterSort()));
    assertThat(list.sort()).isEqualTo("date");
  }

  @Test
  void theCanonicalQueryStringOrdersAndPercentEncodesTheParameters() {
    // AC-3.2: _filter.* (names sorted, values percent-encoded), then _search, then _sort, then
    // _page (omitted on page 1).
    MockHttpServletRequest request = request();
    request.setParameter("_filter.year", "2024");
    request.setParameter("_filter.label", "benzeen & derivaten");
    request.setParameter("_search", "stof");
    request.setParameter("_sort", "-date");
    request.setParameter("_page", "2");

    ListRequest list = ListRequest.ofQueryCollection(request, endpoint(filterSort()));

    assertThat(list.query())
        .isEqualTo(
            "_filter.label=benzeen+%26+derivaten&_filter.year=2024&_search=stof&_sort=-date&_page=2");
    assertThat(list.query(1))
        .isEqualTo(
            "_filter.label=benzeen+%26+derivaten&_filter.year=2024&_search=stof&_sort=-date");
  }

  @Test
  void theCanonicalQueryStringOfABareRequestCarriesOnlyTheAppliedDefaultSort() {
    // AC-3.4: a bare request and an explicit _page=1 share one canonical query string.
    ListRequest bare = ListRequest.ofQueryCollection(request(), endpoint(filterSort()));
    MockHttpServletRequest pageOne = request();
    pageOne.setParameter("_page", "1");
    ListRequest explicit = ListRequest.ofQueryCollection(pageOne, endpoint(filterSort()));
    assertThat(bare.query()).isEqualTo("_sort=date");
    assertThat(explicit.query()).isEqualTo(bare.query());
    assertThat(bare.uri("https://data.example.org/collection/emissions"))
        .isEqualTo(explicit.uri("https://data.example.org/collection/emissions"));
  }

  @Test
  void theListUriKeepsEveryParameter() {
    MockHttpServletRequest request = request();
    request.setParameter("_filter.year", "2024");
    request.setParameter("_sort", "-date");
    request.setParameter("_page", "2");
    ListRequest list = ListRequest.ofQueryCollection(request, endpoint(filterSort()));
    assertThat(list.uri("https://data.example.org/collection/emissions", 3))
        .isEqualTo(
            "https://data.example.org/collection/emissions?_filter.year=2024&_sort=-date&_page=3");
    assertThat(list.uri("https://data.example.org/collection/emissions", 1))
        .isEqualTo("https://data.example.org/collection/emissions?_filter.year=2024&_sort=-date");
  }

  @Test
  void theListUriOfAPageOnlyRequestIsTheDocumentUriItself() {
    // FR-EP-06 (feature 042): unchanged — an endpoint without sorts and no parameters.
    FilterSortConfiguration noSorts = new FilterSortConfiguration(Map.of(), Map.of(), null);
    ListRequest list = ListRequest.ofQueryCollection(request(), endpoint(noSorts));
    assertThat(list.query()).isEmpty();
    assertThat(list.uri("https://data.example.org/collection/emissions"))
        .isEqualTo("https://data.example.org/collection/emissions");
  }

  @Test
  void ofPageStillParsesOnlyThePage() {
    // Feature 042: unchanged for the events endpoint and other page-only lists.
    MockHttpServletRequest request = request();
    request.setParameter("_page", "3");
    ListRequest list = ListRequest.ofPage(request);
    assertThat(list.page()).isEqualTo(3);
    assertThat(list.sort()).isNull();
    assertThat(list.filters()).isEmpty();
    assertThat(list.query()).isEqualTo("_page=3");
  }

  @Test
  void ofStillParsesPropertyInverseSearchAndPage() {
    // Features 004/041: unchanged for the document endpoint's paged lists.
    MockHttpServletRequest request = request();
    request.setParameter("_property", "co:element");
    request.setParameter("_search", "benzeen");
    request.setParameter("_page", "2");
    ListRequest list = ListRequest.of(request);
    assertThat(list).isNotNull();
    assertThat(list.property()).isEqualTo("co:element");
    assertThat(list.search()).isEqualTo("benzeen");
    assertThat(list.sort()).isNull();
    assertThat(list.filters()).isEmpty();
    assertThat(list.query()).isEqualTo("_property=co:element&_search=benzeen&_page=2");
  }
}
