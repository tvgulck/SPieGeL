package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DeploymentInfo;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.FilterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.FilterSortConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.SortConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebConfig;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ContentNegotiationProblemHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ProblemDetailAdvice;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ResourceNotFoundHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Integration tests for feature 087 (FR-EP-06, ADR 0115): a query collection — a {@code collection}
 * endpoint with its own configured {@code query} — may declare a {@code filter-sort} group, and
 * clients filter with {@code _filter.<name>}, sort with {@code _sort}/{@code -_sort} and combine
 * both with {@code _search} and {@code _page}. The filter values travel as typed variables, the
 * sort as the reserved {@code sort} clause, the keyword as the {@code search} variable; the
 * canonical query string carries every parameter into the Hydra links, the format alternates,
 * {@code Content-Location}, the {@code Link} headers and the cache key; invalid parameters answer
 * the 400 problem before any query runs. A subject-bound collection and a query collection without
 * {@code filter-sort} next to it are unchanged.
 */
@SpringBootTest(
    classes = QueryCollectionFilterSortIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class QueryCollectionFilterSortIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String PATH = "/collection/emissions";
  private static final String PLAIN_PATH = "/collection/plain";
  private static final String COLLECTION_URI = BASE + PATH;

  private static final String MEMBER_A = BASE + "/id/skos/a";
  private static final String MEMBER_B = BASE + "/id/skos/b";
  private static final String HYDRA = "http://www.w3.org/ns/hydra/core#";
  private static final String SKOS = "http://www.w3.org/2004/02/skos/core#";
  private static final String RDFS = "http://www.w3.org/2000/01/rdf-schema#";
  private static final String HAS_MORE = "https://w3id.org/spiegel/ns/hasMore";

  private static final String QUERY =
      "CONSTRUCT { ?collection <http://www.w3.org/ns/hydra/core#member> ?member } WHERE { ?member"
          + " a <http://www.w3.org/2004/02/skos/core#Concept> }";

  /** The filter-sort group of the emissions endpoint (feature 087). */
  private static final FilterSortConfiguration FILTER_SORT =
      new FilterSortConfiguration(
          Map.of(
              "year", new FilterConfiguration("year", "integer"),
              "substance", new FilterConfiguration("substance", "iri")),
          Map.of(
              "date", new SortConfiguration("date", "desc"),
              "label", new SortConfiguration("label", "asc")),
          "date");

  /** The last {@link SpResource} and profile the stub use case was called with. */
  private static final AtomicReference<SpResource> capturedResource = new AtomicReference<>();

  private static final AtomicReference<Profile> capturedProfile = new AtomicReference<>();

  /** The number of queries the stub use case answered. */
  private static final AtomicInteger calls = new AtomicInteger();

  /** The in-memory cache the collection handler serves from. */
  private static final StubDescriptionCache cache = new StubDescriptionCache();

  @Autowired private MockMvc mockMvc;

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    TenantResolver.class,
    TenantFilter.class,
    RequestIdFilter.class,
    EndpointRouteRegistrar.class,
    MetricsRecorder.class,
    ResourceNotFoundHandler.class,
    ProblemDetailAdvice.class,
    ContentNegotiationProblemHandler.class,
    WebConfig.class
  })
  static class TestApp {

    @Bean
    WebAdapterConfiguration webAdapterConfiguration() {
      TenantConfiguration example =
          new TenantConfiguration(
              "example",
              URI.create(BASE),
              "data.example.org",
              null,
              List.of(
                  // Feature 087: a query collection with a filter-sort group.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.COLLECTION,
                      PATH,
                      null,
                      0,
                      null,
                      List.of(),
                      "default",
                      null,
                      QUERY,
                      EndpointConfiguration.DESCRIBES_RESOURCE,
                      FILTER_SORT),
                  // Feature 042: a query collection without filter-sort, unchanged.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.COLLECTION,
                      PLAIN_PATH,
                      null,
                      0,
                      null,
                      List.of(),
                      "default",
                      null,
                      QUERY,
                      EndpointConfiguration.DESCRIBES_RESOURCE,
                      null),
                  // Feature 022: a subject-bound collection next to it, unchanged.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.COLLECTION,
                      "/collection/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}")),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of("imjv", BASE + "/ns#"),
              null,
              null,
              Map.of(),
              List.of("nl", "en"),
              List.of(),
              List.of(),
              List.of(),
              null,
              null,
              List.of(),
              null,
              List.of(),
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
      return new WebAdapterConfiguration(List.of(example), List.of());
    }

    @Bean
    DeploymentInfo deploymentInfo() {
      return new DeploymentInfo("test-boot");
    }

    @Bean
    DescriptionCache descriptionCache() {
      return cache;
    }

    /**
     * Stub that answers every query collection with a page graph and captures the resource it was
     * called with, so the tests can pin the variables the handler built; the subject-bound
     * collection {@code 42} is described with two {@code skos:member} members.
     */
    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        capturedResource.set(spResource);
        capturedProfile.set(profile);
        calls.incrementAndGet();
        if (("example:" + PATH).equals(spResource.configid())
            || ("example:" + PLAIN_PATH).equals(spResource.configid())) {
          if (!"list".equals(profile.name())) {
            throw new IllegalStateException("query collection must be served as profile list");
          }
          return pageGraph(spResource);
        }
        switch (spResource.localid()) {
          case "42" -> {
            return collectionGraph();
          }
          default -> throw new ResourceNotFoundException(spResource);
        }
      };
    }

    /** The page graph: members A and B and the has-more marker on page 1. */
    private static Graph pageGraph(SpResource spResource) {
      SimpleRDF rdf = new SimpleRDF();
      Graph graph = rdf.createGraph();
      IRI collection = rdf.createIRI(spResource.variables().get("collection"));
      graph.add(collection, rdf.createIRI(RDFS + "label"), rdf.createLiteral("Emissies", "nl"));
      graph.add(collection, rdf.createIRI(HYDRA + "member"), rdf.createIRI(MEMBER_A));
      graph.add(collection, rdf.createIRI(HYDRA + "member"), rdf.createIRI(MEMBER_B));
      graph.add(collection, rdf.createIRI(HAS_MORE), rdf.createLiteral("true"));
      graph.add(
          rdf.createIRI(MEMBER_A),
          rdf.createIRI(SKOS + "prefLabel"),
          rdf.createLiteral("Lid A", "nl"));
      graph.add(
          rdf.createIRI(MEMBER_B),
          rdf.createIRI(SKOS + "prefLabel"),
          rdf.createLiteral("Lid B", "nl"));
      return graph;
    }

    /** The description graph of the subject-bound collection: its label and two members. */
    private static Graph collectionGraph() {
      SimpleRDF rdf = new SimpleRDF();
      Graph graph = rdf.createGraph();
      IRI collection = rdf.createIRI(BASE + "/id/skos/42");
      graph.add(
          collection, rdf.createIRI(SKOS + "prefLabel"), rdf.createLiteral("Testcollectie", "nl"));
      graph.add(collection, rdf.createIRI(SKOS + "member"), rdf.createIRI(MEMBER_A));
      graph.add(collection, rdf.createIRI(SKOS + "member"), rdf.createIRI(MEMBER_B));
      return graph;
    }
  }

  @BeforeEach
  void resetStubs() {
    capturedResource.set(null);
    capturedProfile.set(null);
    calls.set(0);
    cache.clear();
  }

  /** Sets the server name of the request, as the servlet container would from the Host header. */
  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
  }

  private MvcResult getOk(String url) throws Exception {
    return mockMvc
        .perform(get(url).with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isOk())
        .andReturn();
  }

  @Test
  void theFilterValueTravelsAsItsTypedVariable() throws Exception {
    // AC-1.1: _filter.year=2024 binds the configured variable year as the typed integer literal.
    getOk(PATH + "?_filter.year=2024");
    assertThat(capturedResource.get().variables())
        .containsEntry("integer:year", "2024")
        .doesNotContainKey("year");
  }

  @Test
  void theIriFilterValueIsExpandedWithTheTenantPrefixMap() throws Exception {
    // AC-1.3: a prefixed name is expanded like a _property value.
    getOk(PATH + "?_filter.substance=imjv:benzeen");
    assertThat(capturedResource.get().variables())
        .containsEntry("iri:substance", BASE + "/ns#benzeen");
  }

  @Test
  void anIriFilterValueThatIsAlreadyAbsoluteIsKept() throws Exception {
    // The parameter value is set directly, as the servlet container decodes it from the request
    // URL (a client's '#' travels percent-encoded as %23; the canonical query string renders it
    // back encoded).
    mockMvc
        .perform(
            get(PATH)
                .param("_filter.substance", BASE + "/ns#benzeen")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isOk());
    assertThat(capturedResource.get().variables())
        .containsEntry("iri:substance", BASE + "/ns#benzeen");
  }

  @Test
  void anUnknownPrefixInAnIriFilterValueAnswers400WithoutAQuery() throws Exception {
    // AC-1.3/AC-4.4: the expansion fails before any query runs.
    mockMvc
        .perform(
            get(PATH + "?_filter.substance=xx:benzeen")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isBadRequest());
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void aBlankFilterValueMeansTheFilterIsAbsent() throws Exception {
    // AC-1.4: like a blank _search.
    getOk(PATH + "?_filter.year=");
    assertThat(capturedResource.get().variables()).doesNotContainKey("integer:year");
  }

  @Test
  void theSortTravelsAsTheSubstitutedClause() throws Exception {
    // AC-2.1: _sort=date with configured direction desc substitutes DESC(?date).
    getOk(PATH + "?_sort=date");
    assertThat(capturedResource.get().variables()).containsEntry("sort", "DESC(?date)");
  }

  @Test
  void aReversedSortReversesTheConfiguredDirection() throws Exception {
    // AC-2.2: _sort=-date reverses the configured desc to ASC(?date).
    getOk(PATH + "?_sort=-date");
    assertThat(capturedResource.get().variables()).containsEntry("sort", "ASC(?date)");
  }

  @Test
  void anAscendingSortRendersTheBareVariable() throws Exception {
    // The configured asc renders as the bare variable; reversed it becomes DESC(?label).
    getOk(PATH + "?_sort=label");
    assertThat(capturedResource.get().variables()).containsEntry("sort", "?label");
    getOk(PATH + "?_sort=-label");
    assertThat(capturedResource.get().variables()).containsEntry("sort", "DESC(?label)");
  }

  @Test
  void anAbsentSortAppliesTheConfiguredDefault() throws Exception {
    // AC-2.3: without _sort the default-sort applies.
    getOk(PATH);
    assertThat(capturedResource.get().variables()).containsEntry("sort", "DESC(?date)");
  }

  @Test
  void anEndpointWithoutSortsPassesNoSortVariable() throws Exception {
    // AC-2.3: on an endpoint without sorts the query's own order stands.
    getOk(PLAIN_PATH);
    assertThat(capturedResource.get().variables()).doesNotContainKey("sort");
  }

  @Test
  void theSearchKeywordPassesThroughWheneverPresent() throws Exception {
    // ADR 0115 open point 4, as the spec chose: _search passes through, opt-in by the query.
    // The second half pins the deliberate deviation from a strict AC-5.3 reading (documented in
    // ADR 0115 and spec 087): on a query collection WITHOUT filter-sort, _search now binds where
    // feature 042 ignored it — pinned here so the deviation stays deliberate, not silent.
    getOk(PATH + "?_search=benzeen");
    assertThat(capturedResource.get().variables()).containsEntry("search", "benzeen");
    getOk(PLAIN_PATH + "?_search=benzeen");
    assertThat(capturedResource.get().variables()).containsEntry("search", "benzeen");
  }

  @Test
  void theSearchKeywordGetsItsOwnCacheEntriesOnAnEndpointWithoutFilterSort() throws Exception {
    // Continuation of the documented AC-5.3 deviation above: on a query collection without
    // filter-sort the _search keyword takes part in the canonical query string, so keyword
    // variants get their own cache entry (the ADR 0068 trade-off) — where feature 042 ignored
    // the keyword entirely.
    getOk(PLAIN_PATH + "?_search=benzeen");
    getOk(PLAIN_PATH + "?_search=benzeen");
    assertThat(calls.get()).isEqualTo(1);
    getOk(PLAIN_PATH + "?_search=zuurstof");
    assertThat(calls.get()).isEqualTo(2);
    assertThat(capturedResource.get().variables()).containsEntry("search", "zuurstof");
  }

  @Test
  void oneRequestCombinesFilterSortSearchAndPage() throws Exception {
    // AC-3.1: all four parameters in one request.
    getOk(PATH + "?_filter.year=2024&_sort=-date&_search=benzeen&_page=2");
    Map<String, String> variables = capturedResource.get().variables();
    assertThat(variables)
        .containsEntry("integer:year", "2024")
        .containsEntry("sort", "ASC(?date)")
        .containsEntry("search", "benzeen")
        .containsEntry("page", "2");
  }

  @Test
  void thePaginationLinksAndAlternatesCarryTheCanonicalQueryString() throws Exception {
    // AC-3.2: hydra:first/next, the Link alternates and Content-Location keep every parameter.
    MvcResult result = getOk(PATH + "?_filter.year=2024&_sort=-date&_page=2");
    String canonical = "_filter.year=2024&_sort=-date";
    assertThat(result.getResponse().getHeaders(HttpHeaders.LINK).toString())
        .contains("<" + COLLECTION_URI + ".ttl?" + canonical + "&_page=2>")
        .contains("<" + COLLECTION_URI + ".html?" + canonical + "&_page=2>");
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .contains("<" + COLLECTION_URI + "?" + canonical + ">") // hydra:first
        .contains("<" + COLLECTION_URI + "?" + canonical + "&_page=3>"); // hydra:next
  }

  @Test
  void eachCombinationGetsItsOwnCacheEntryAndEntityTag() throws Exception {
    // AC-3.3: the cache-key profile string is list: plus the canonical query string.
    getOk(PATH + "?_filter.year=2024");
    getOk(PATH + "?_filter.year=2024");
    assertThat(calls.get()).isEqualTo(1);
    getOk(PATH + "?_filter.year=2025");
    assertThat(calls.get()).isEqualTo(2);
    getOk(PATH + "?_filter.year=2024&_sort=-date");
    assertThat(calls.get()).isEqualTo(3);

    MvcResult first = getOk(PATH + "?_filter.year=2024");
    String etag = first.getResponse().getHeader(HttpHeaders.ETAG);
    mockMvc
        .perform(
            get(PATH + "?_filter.year=2024")
                .with(serverName("data.example.org"))
                .accept("text/turtle")
                .header(HttpHeaders.IF_NONE_MATCH, etag))
        .andExpect(status().isNotModified())
        .andExpect(header().string(HttpHeaders.ETAG, etag));
    assertThat(calls.get()).isEqualTo(3);
  }

  @Test
  void aBareRequestAndAnExplicitPageOneShareOneCacheEntry() throws Exception {
    // AC-3.4: the canonical query string omits the page on page 1.
    getOk(PATH);
    getOk(PATH + "?_page=1");
    assertThat(calls.get()).isEqualTo(1);
  }

  @Test
  void anUnknownFilterNameAnswers400WithoutAQuery() throws Exception {
    // AC-4.1/AC-4.4.
    mockMvc
        .perform(
            get(PATH + "?_filter.unknown=2024")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isBadRequest());
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void anUnknownSortNameAnswers400WithoutAQuery() throws Exception {
    mockMvc
        .perform(
            get(PATH + "?_sort=unknown").with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isBadRequest());
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void aLexicallyInvalidFilterValueAnswers400WithoutAQuery() throws Exception {
    // AC-4.2/AC-4.4: integer not a number.
    mockMvc
        .perform(
            get(PATH + "?_filter.year=twintig")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isBadRequest());
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void aRepeatedFilterAnswers400WithoutAQuery() throws Exception {
    // AC-4.2/AC-4.4.
    mockMvc
        .perform(
            get(PATH + "?_filter.year=2024&_filter.year=2025")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isBadRequest());
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void aFilterOnAnEndpointWithoutFilterSortAnswers400WithoutAQuery() throws Exception {
    // AC-4.3/AC-4.4: the plain query collection configures no filter-sort.
    mockMvc
        .perform(
            get(PLAIN_PATH + "?_filter.year=2024")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isBadRequest());
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void aSortOnAnEndpointWithoutFilterSortAnswers400WithoutAQuery() throws Exception {
    mockMvc
        .perform(
            get(PLAIN_PATH + "?_sort=date")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isBadRequest());
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void theSubjectBoundCollectionNextToItIsUnchangedAndStrict() throws Exception {
    // Feature 022: unchanged — and AC-4.3: the reserved namespace answers 400 there too.
    MvcResult result =
        mockMvc
            .perform(
                get("/collection/skos/42")
                    .with(serverName("data.example.org"))
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains(MEMBER_A).contains(MEMBER_B);
    assertThat(capturedProfile.get().name()).isEqualTo("default");

    mockMvc
        .perform(
            get("/collection/skos/42?_filter.year=2024")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isBadRequest());
    mockMvc
        .perform(
            get("/collection/skos/42?_sort=date")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void theQueryCollectionWithoutFilterSortKeepsWorkingUnchanged() throws Exception {
    // AC-5.3, pinned for what this test actually covers: a plain paged request on an endpoint
    // without filter-sort works as feature 042 left it. The two documented deviations from a
    // strict AC-5.3 reading are pinned separately: the _search pass-through in
    // theSearchKeywordPassesThroughWheneverPresent and
    // theSearchKeywordGetsItsOwnCacheEntriesOnAnEndpointWithoutFilterSort,
    // and the _filter.*/_sort 400 (mandated by AC-4.3) in
    // aFilterOnAnEndpointWithoutFilterSortAnswers400WithoutAQuery and
    // aSortOnAnEndpointWithoutFilterSortAnswers400WithoutAQuery.
    MvcResult result = getOk(PLAIN_PATH + "?_page=2");
    assertThat(capturedResource.get().variables())
        .containsEntry("page", "2")
        .doesNotContainKey("sort")
        .doesNotContainKey("integer:year");
    assertThat(result.getResponse().getContentAsString()).contains(MEMBER_A);
  }

  @Test
  void theHtmlPageRendersTheFilteredList() throws Exception {
    // The HTML answer is the same cached graph, rendered with the canonical query string in its
    // alternates.
    MvcResult result =
        mockMvc
            .perform(
                get(PATH + "?_filter.year=2024")
                    .with(serverName("data.example.org"))
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    assertThat(result.getResponse().getContentAsString())
        .contains("<h1>Emissies</h1>")
        .contains("<a href=\"" + MEMBER_A + "\">Lid A</a>")
        .contains("<a href=\"" + MEMBER_B + "\">Lid B</a>");
    assertThat(result.getResponse().getHeaders(HttpHeaders.LINK).toString())
        .contains("_filter.year=2024");
  }
}
