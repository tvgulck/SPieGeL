package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.FilterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.FilterSortConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.SortConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidListParameterException;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidListParameterException.Reason;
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
        filterSort,
        null,
        null);
  }

  private static FilterSortConfiguration filterSort() {
    // Feature 098 (ADR 0126): searchEnabled appended at the END — true here, because the fixture
    // serves the tests that send a _search keyword; the search-gate tests build their own group.
    return new FilterSortConfiguration(
        Map.of(
            "year", new FilterConfiguration("year", "integer", null),
            "substance", new FilterConfiguration("substance", "iri", null),
            "label", new FilterConfiguration("label", "string", null)),
        Map.of(
            "date", new SortConfiguration("date", "desc", null),
            "label", new SortConfiguration("label", "asc", null)),
        "date",
        true);
  }

  /** The same group with search not enabled (feature 098, decision 3). */
  private static FilterSortConfiguration filterSortWithoutSearch() {
    return new FilterSortConfiguration(
        Map.of("year", new FilterConfiguration("year", "integer", null)),
        Map.of("date", new SortConfiguration("date", "desc", null)),
        "date",
        false);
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
            Map.of("year", new FilterConfiguration("year", "integer", null)),
            Map.of(),
            null,
            false);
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
            Map.of("from", new FilterConfiguration("from", "date", null)), Map.of(), null, false);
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
            Map.of("year", new FilterConfiguration("year", "integer", null)),
            Map.of(),
            null,
            false);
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
    FilterSortConfiguration noSorts = new FilterSortConfiguration(Map.of(), Map.of(), null, false);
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

  @Test
  void aRepeatedSortIsRefused() {
    // Feature 098 (ADR 0126, decision 1): a repeated _sort answers 400 — multi-field sort is a
    // non-goal. RED-first: the pre-fix code throws nothing, the first value silently wins.
    MockHttpServletRequest request = request();
    request.addParameter("_sort", "date");
    request.addParameter("_sort", "label");
    assertThatThrownBy(() -> ListRequest.ofQueryCollection(request, endpoint(filterSort())))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("must not be repeated");
  }

  @Test
  void aRepeatedSortWithTheSameValueIsStillRefused() {
    // Feature 098: the same value twice is still a repeated parameter, not a multi-field sort.
    // RED-first: the pre-fix code throws nothing.
    MockHttpServletRequest request = request();
    request.addParameter("_sort", "date");
    request.addParameter("_sort", "date");
    assertThatThrownBy(() -> ListRequest.ofQueryCollection(request, endpoint(filterSort())))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void aSearchKeywordOnAnEndpointWithoutFilterSortIsRefused() {
    // Feature 098 (ADR 0126, decision 3): search requires an explicitly enabled search filter, so
    // on an endpoint without the group a present keyword answers 400 instead of passing through.
    // RED-first: the pre-fix code passes the keyword through and throws nothing.
    MockHttpServletRequest request = request();
    request.setParameter("_search", "benzeen");
    assertThatThrownBy(() -> ListRequest.ofQueryCollection(request, endpoint(null)))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void aSearchKeywordOnAnEndpointWithoutSearchEnabledIsRefused() {
    // Feature 098 (ADR 0126, decision 3): the group exists but search is not enabled — the keyword
    // is refused. Compile-level red on the pre-fix code (the record component did not exist).
    MockHttpServletRequest request = request();
    request.setParameter("_search", "benzeen");
    assertThatThrownBy(
            () -> ListRequest.ofQueryCollection(request, endpoint(filterSortWithoutSearch())))
        .isInstanceOf(InvalidListParameterException.class)
        .hasMessageContaining("_search");
  }

  @Test
  void aBlankSearchKeywordIsAbsentEvenWhenSearchIsNotEnabled() {
    // Feature 098: blank means absent on every list, so a blank keyword is not refused by the gate.
    MockHttpServletRequest request = request();
    request.setParameter("_search", "  ");
    ListRequest list = ListRequest.ofQueryCollection(request, endpoint(filterSortWithoutSearch()));
    assertThat(list.search()).isNull();
  }

  @Test
  void theSearchKeywordIsParsedWhenSearchIsEnabled() {
    // Feature 098: with search-enabled the keyword passes through as before, opt-in by the query.
    MockHttpServletRequest request = request();
    request.setParameter("_search", "benzeen");
    ListRequest list = ListRequest.ofQueryCollection(request, endpoint(filterSort()));
    assertThat(list.search()).isEqualTo("benzeen");
  }

  @Test
  void theUnknownFilterRaisesTheListParameterSubtype() {
    // Feature 098 (ADR 0126, decision 2): the refusal carries a reason, so the advice can answer a
    // browser with the friendly page. Compile-level red pre-fix (the subtype did not exist).
    MockHttpServletRequest request = request();
    request.setParameter("_filter.unknown", "2024");
    Throwable thrown =
        catchThrowable(() -> ListRequest.ofQueryCollection(request, endpoint(filterSort())));
    assertThat(thrown).isInstanceOf(InvalidListParameterException.class);
    assertThat(((InvalidListParameterException) thrown).reason()).isEqualTo(Reason.UNKNOWN_FILTER);
  }

  @Test
  void theUnknownSortRaisesTheListParameterSubtype() {
    MockHttpServletRequest request = request();
    request.setParameter("_sort", "unknown");
    Throwable thrown =
        catchThrowable(() -> ListRequest.ofQueryCollection(request, endpoint(filterSort())));
    assertThat(thrown).isInstanceOf(InvalidListParameterException.class);
    assertThat(((InvalidListParameterException) thrown).reason()).isEqualTo(Reason.UNKNOWN_SORT);
  }

  @Test
  void aRepeatedFilterRaisesTheListParameterSubtype() {
    MockHttpServletRequest request = request();
    request.addParameter("_filter.year", "2024");
    request.addParameter("_filter.year", "2025");
    Throwable thrown =
        catchThrowable(() -> ListRequest.ofQueryCollection(request, endpoint(filterSort())));
    assertThat(thrown).isInstanceOf(InvalidListParameterException.class);
    assertThat(((InvalidListParameterException) thrown).reason()).isEqualTo(Reason.REPEATED_FILTER);
  }

  @Test
  void aRepeatedSortRaisesTheListParameterSubtype() {
    MockHttpServletRequest request = request();
    request.addParameter("_sort", "date");
    request.addParameter("_sort", "label");
    Throwable thrown =
        catchThrowable(() -> ListRequest.ofQueryCollection(request, endpoint(filterSort())));
    assertThat(thrown).isInstanceOf(InvalidListParameterException.class);
    assertThat(((InvalidListParameterException) thrown).reason()).isEqualTo(Reason.REPEATED_SORT);
  }

  @Test
  void anInvalidFilterValueRaisesTheListParameterSubtype() {
    MockHttpServletRequest request = request();
    request.setParameter("_filter.year", "twintig");
    Throwable thrown =
        catchThrowable(() -> ListRequest.ofQueryCollection(request, endpoint(filterSort())));
    assertThat(thrown).isInstanceOf(InvalidListParameterException.class);
    assertThat(((InvalidListParameterException) thrown).reason())
        .isEqualTo(Reason.INVALID_FILTER_VALUE);
  }

  @Test
  void aListParameterOnAnEndpointWithoutTheGroupRaisesNotConfigured() {
    MockHttpServletRequest request = request();
    request.setParameter("_filter.year", "2024");
    Throwable thrown = catchThrowable(() -> ListRequest.ofQueryCollection(request, endpoint(null)));
    assertThat(thrown).isInstanceOf(InvalidListParameterException.class);
    assertThat(((InvalidListParameterException) thrown).reason()).isEqualTo(Reason.NOT_CONFIGURED);
  }

  @Test
  void aSearchKeywordWithoutSearchEnabledRaisesSearchNotEnabled() {
    MockHttpServletRequest request = request();
    request.setParameter("_search", "benzeen");
    Throwable thrown =
        catchThrowable(
            () -> ListRequest.ofQueryCollection(request, endpoint(filterSortWithoutSearch())));
    assertThat(thrown).isInstanceOf(InvalidListParameterException.class);
    assertThat(((InvalidListParameterException) thrown).reason())
        .isEqualTo(Reason.SEARCH_NOT_ENABLED);
  }
}
