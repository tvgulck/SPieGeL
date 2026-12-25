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
import be.vlaanderen.omgeving.spiegel.application.service.GetResourceService;
import be.vlaanderen.omgeving.spiegel.model.ListPageGraph;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonValue;
import java.io.StringReader;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.rdf.api.BlankNode;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.api.Triple;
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
  private static final String NOSEARCH_PATH = "/collection/nosearch";
  private static final String COLLECTION_URI = BASE + PATH;
  private static final String EMISSION_COLLECTION_URI = COLLECTION_URI + "?_sort=date";

  private static final String MEMBER_A = BASE + "/id/skos/a";
  private static final String MEMBER_B = BASE + "/id/skos/b";
  private static final String MEMBER_C = BASE + "/id/skos/c";
  private static final String MEMBER_ABSENT = BASE + "/id/skos/absent";
  private static final String HYDRA = "http://www.w3.org/ns/hydra/core#";
  private static final String SKOS = "http://www.w3.org/2004/02/skos/core#";
  private static final String RDFS = "http://www.w3.org/2000/01/rdf-schema#";
  private static final String HAS_MORE = "https://w3id.org/spiegel/ns/hasMore";

  private static final String QUERY =
      "CONSTRUCT { ?collection <http://www.w3.org/ns/hydra/core#member> ?member } WHERE { ?member"
          + " a <http://www.w3.org/2004/02/skos/core#Concept> }";

  /**
   * The filter-sort group of the emissions endpoint (feature 087; feature 098, ADR 0126: labels on
   * some fields — the others fall back to the technical name — and search enabled, appended at the
   * END of the records per the insertion-position rule).
   */
  private static final FilterSortConfiguration FILTER_SORT =
      new FilterSortConfiguration(
          Map.of(
              "year", new FilterConfiguration("year", "integer", "Jaar"),
              "substance", new FilterConfiguration("substance", "iri", null)),
          Map.of(
              "date", new SortConfiguration("date", "desc", "Datum"),
              "label", new SortConfiguration("label", "asc", null)),
          "date",
          true);

  /** The filter-sort group of the nosearch endpoint: filters and sorts, but search not enabled. */
  private static final FilterSortConfiguration FILTER_SORT_NOSEARCH =
      new FilterSortConfiguration(
          Map.of("year", new FilterConfiguration("year", "integer", null)),
          Map.of("date", new SortConfiguration("date", "desc", null)),
          "date",
          false);

  /** The last {@link SpResource} and profile the stub use case was called with. */
  private static final AtomicReference<SpResource> capturedResource = new AtomicReference<>();

  private static final AtomicReference<Profile> capturedProfile = new AtomicReference<>();

  /** The number of queries the stub use case answered. */
  private static final AtomicInteger calls = new AtomicInteger();

  /** The in-memory cache the collection handler serves from. */
  private static final StubDescriptionCache cache = new StubDescriptionCache();

  /**
   * Optional graph fixtures for the new emission-order tests; null keeps every legacy test ungated.
   */
  private static final AtomicReference<Graph> queryGraphOverride = new AtomicReference<>();

  private static final AtomicReference<Graph> subjectBoundGraphOverride = new AtomicReference<>();

  /** Routes only the genuine ceiling test through the real application service. */
  private static final AtomicReference<GetResourceUseCase> useCaseOverride =
      new AtomicReference<>();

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
                      FILTER_SORT,
                      null,
                      null),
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
                      null,
                      null,
                      null),
                  // Feature 098 (ADR 0126): a query collection with filter-sort but search not
                  // enabled — the form renders without the keyword input, and _search answers 400.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.COLLECTION,
                      NOSEARCH_PATH,
                      null,
                      0,
                      null,
                      List.of(),
                      "default",
                      null,
                      QUERY,
                      EndpointConfiguration.DESCRIBES_RESOURCE,
                      FILTER_SORT_NOSEARCH,
                      null,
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
        GetResourceUseCase override = useCaseOverride.get();
        if (override != null) {
          return override.getResourceDescription(userContext, spResource, profile);
        }
        if (("example:" + PATH).equals(spResource.configid())
            || ("example:" + PLAIN_PATH).equals(spResource.configid())
            || ("example:" + NOSEARCH_PATH).equals(spResource.configid())) {
          if (!"list".equals(profile.name())) {
            throw new IllegalStateException("query collection must be served as profile list");
          }
          Graph graph = queryGraphOverride.get();
          return graph != null ? graph : pageGraph(spResource);
        }
        switch (spResource.localid()) {
          case "42" -> {
            Graph graph = subjectBoundGraphOverride.get();
            return graph != null ? graph : collectionGraph();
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
    queryGraphOverride.set(null);
    subjectBoundGraphOverride.set(null);
    useCaseOverride.set(null);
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
  void theSearchKeywordPassesThroughOnlyWhenSearchIsEnabled() throws Exception {
    // Feature 098 (ADR 0126, decision 3) — the deliberate amendment of ADR 0115 open point 4 and
    // of the spec 087 AC-5.3 deviation (proposed amendments recorded in ADR 0126/spec 098; the
    // completed URI track owns the edits to ADR 0115 and spec 087 themselves): _search is parsed
    // only when the endpoint explicitly enables search. The emissions endpoint enables it; the
    // plain query collection without filter-sort refuses the keyword with 400 — where the old pin
    // theSearchKeywordPassesThroughWheneverPresent pinned the pass-through.
    getOk(PATH + "?_search=benzeen");
    assertThat(capturedResource.get().variables()).containsEntry("search", "benzeen");
    mockMvc
        .perform(
            get(PLAIN_PATH + "?_search=benzeen")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isBadRequest());
    assertThat(calls.get()).isEqualTo(1);
  }

  @Test
  void theSearchKeywordGetsItsOwnCacheEntriesOnAnEndpointWithSearchEnabled() throws Exception {
    // Feature 098: on an endpoint WITH search enabled the keyword takes part in the canonical
    // query string, so keyword variants get their own cache entry (the ADR 0068 trade-off). This
    // replaces the old pin on an endpoint WITHOUT filter-sort, which the search gate reverses.
    getOk(PATH + "?_search=benzeen");
    getOk(PATH + "?_search=benzeen");
    assertThat(calls.get()).isEqualTo(1);
    getOk(PATH + "?_search=zuurstof");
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
    // without filter-sort works as feature 042 left it. The documented deviations from a strict
    // AC-5.3 reading are pinned separately: the _search gate (feature 098, ADR 0126 — the
    // amendment of the feature 087 pass-through) in
    // theSearchKeywordPassesThroughOnlyWhenSearchIsEnabled, and the _filter.*/_sort 400 (mandated
    // by AC-4.3) in aFilterOnAnEndpointWithoutFilterSortAnswers400WithoutAQuery and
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

  @Test
  void aRepeatedSortAnswers400ForABrowser() throws Exception {
    // Feature 098 (ADR 0126, decision 1): a repeated _sort is refused, also for a browser.
    // RED-first: the pre-fix code silently accepts the first value and answers 200.
    mockMvc
        .perform(
            get(PATH + "?_sort=date&_sort=label")
                .with(serverName("data.example.org"))
                .accept("text/html"))
        .andExpect(status().isBadRequest());
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void aRepeatedSortStillAnswersTheProblemJsonForAMachineClient() throws Exception {
    // Feature 098: the machine contract is unchanged — 400 application/problem+json.
    // RED-first: the pre-fix code answers 200.
    mockMvc
        .perform(
            get(PATH + "?_sort=date&_sort=label")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void anUnknownSortAnswersAFriendlyHtmlErrorForABrowser() throws Exception {
    // Feature 098 (ADR 0126, decision 2): a browser gets a friendly HTML error page, not the raw
    // problem+json detail. RED-first: the pre-fix code answers 400 application/problem+json.
    mockMvc
        .perform(
            get(PATH + "?_sort=unknown").with(serverName("data.example.org")).accept("text/html"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("text/html"));
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void theHtmlPageRendersTheFilterSortForm() throws Exception {
    // Feature 098 (ADR 0126): a query collection with a filter-sort group renders the form.
    // RED-first: the pre-fix template has no form at all.
    MvcResult result =
        mockMvc
            .perform(get(PATH).with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("<form");
  }

  @Test
  void theHtmlPageWithTheFormSendsFormActionSelf() throws Exception {
    // Feature 098 (ADR 0126, CSP): the collection page's CSP gains form-action 'self'.
    // RED-first: the pre-fix header lacks the directive.
    mockMvc
        .perform(get(PATH).with(serverName("data.example.org")).accept("text/html"))
        .andExpect(status().isOk())
        .andExpect(
            header()
                .string(
                    "Content-Security-Policy",
                    org.hamcrest.Matchers.containsString("form-action 'self'")));
  }

  // ---------------------------------------------------------------------------------------------
  // Feature 098 (ADR 0126): the form model, prefilling, labels and the friendly error page.
  // ---------------------------------------------------------------------------------------------

  private MvcResult getHtml(String url) throws Exception {
    return mockMvc
        .perform(get(url).with(serverName("data.example.org")).accept("text/html"))
        .andExpect(status().isOk())
        .andReturn();
  }

  @Test
  void theFormHasTheCanonicalFieldsAndNoPageField() throws Exception {
    // Feature 098: the form's fields are the canonical list parameters themselves, so no hidden
    // inputs are needed; the action is the suffix-stripped document URI; a submit carries no
    // _page, so any change restarts at page 1 (the feature 041 pattern).
    org.jsoup.nodes.Document document =
        HtmlStructureAsserts.parse(getHtml(PATH + "?_filter.year=2024"));
    org.jsoup.nodes.Element form = document.selectFirst("form");
    assertThat(form).as("the filter/sort form is rendered").isNotNull();
    assertThat(form.attr("method")).isEqualTo("get");
    assertThat(form.attr("action")).isEqualTo(COLLECTION_URI);
    assertThat(form.select("[name=_filter.year]")).hasSize(1);
    assertThat(form.select("[name=_filter.substance]")).hasSize(1);
    assertThat(form.select("select[name=_sort]")).hasSize(1);
    assertThat(form.select("[name=_search]")).hasSize(1);
    assertThat(form.select("[name=_page]"))
        .as("no _page field: a submit restarts at page 1")
        .isEmpty();
  }

  @Test
  void theFormPrefillsTheCurrentFilterSortAndSearchValues() throws Exception {
    // Feature 098: current-value prefilling — the raw filter values, the effective sort and the
    // keyword.
    org.jsoup.nodes.Document document =
        HtmlStructureAsserts.parse(
            getHtml(PATH + "?_filter.year=2024&_sort=-date&_search=benzeen"));
    org.jsoup.nodes.Element form = document.selectFirst("form");
    assertThat(form).isNotNull();
    assertThat(form.selectFirst("[name=_filter.year]").attr("value")).isEqualTo("2024");
    assertThat(form.selectFirst("[name=_filter.substance]").attr("value")).isEmpty();
    assertThat(form.selectFirst("[name=_search]").attr("value")).isEqualTo("benzeen");
    org.jsoup.nodes.Element selected = form.selectFirst("select[name=_sort] option[selected]");
    assertThat(selected).as("the current sort option is selected").isNotNull();
    assertThat(selected.attr("value")).isEqualTo("-date");
  }

  @Test
  void theSortSelectOffersEachConfiguredSortInBothDirectionsPlusTheDefault() throws Exception {
    // Feature 098: option values "" (default order), <name> and -<name> per configured sort, with
    // the direction conveyed in the option text. The page language is the tenant default (nl).
    org.jsoup.nodes.Document document = HtmlStructureAsserts.parse(getHtml(PATH));
    org.jsoup.nodes.Element select = document.selectFirst("form select[name=_sort]");
    assertThat(select).isNotNull();
    org.jsoup.select.Elements options = select.select("option");
    assertThat(options.stream().map(option -> option.attr("value")).toList())
        .containsExactly("", "date", "-date", "label", "-label");
    assertThat(options.get(0).text()).isEqualTo("Standaardvolgorde");
    // The configured label "Datum" with the configured direction desc; reversed -date ascends.
    assertThat(options.get(1).text()).isEqualTo("Datum (aflopend)");
    assertThat(options.get(2).text()).isEqualTo("Datum (oplopend)");
    // No configured label on "label": the technical name is the fallback.
    assertThat(options.get(3).text()).isEqualTo("label (oplopend)");
    assertThat(options.get(4).text()).isEqualTo("label (aflopend)");
    // A bare request applies the default sort, so that option is the prefilled one.
    assertThat(options.get(1).hasAttr("selected")).isTrue();
    assertThat(options.get(0).hasAttr("selected")).isFalse();
  }

  @Test
  void theFilterInputsUseTheConfiguredLabelsAndTheTechnicalNameFallback() throws Exception {
    // Feature 098 (Q2 settled): the optional single-string label from the configuration; the
    // technical name when none is configured. Labels come from configuration, not InterfaceTexts.
    org.jsoup.nodes.Document document = HtmlStructureAsserts.parse(getHtml(PATH));
    org.jsoup.nodes.Element form = document.selectFirst("form");
    assertThat(form).isNotNull();
    assertThat(form.selectFirst("label[for=\"filter-year\"]").text()).isEqualTo("Jaar");
    assertThat(form.selectFirst("label[for=\"filter-substance\"]").text()).isEqualTo("substance");
    // The input types are progressive hints per datatype; the server check stays authoritative.
    assertThat(form.selectFirst("#filter-year").attr("type")).isEqualTo("number");
    assertThat(form.selectFirst("#filter-substance").attr("type")).isEqualTo("text");
  }

  @Test
  void theSearchInputAppearsOnlyWhenSearchIsEnabled() throws Exception {
    // Feature 098 (decision 3): the keyword input iff search-enabled is true. Honest labelling:
    // the presence half is RED pre-fix (no form at all); the absence half passed vacuously
    // pre-fix, because no page rendered a form.
    org.jsoup.nodes.Document withSearch = HtmlStructureAsserts.parse(getHtml(PATH));
    assertThat(withSearch.selectFirst("form [name=_search]")).isNotNull();
    org.jsoup.nodes.Document withoutSearch = HtmlStructureAsserts.parse(getHtml(NOSEARCH_PATH));
    org.jsoup.nodes.Element form = withoutSearch.selectFirst("form");
    assertThat(form).as("the nosearch endpoint still renders the form").isNotNull();
    assertThat(form.select("[name=_search]")).isEmpty();
    assertThat(form.select("[name=_filter.year]")).hasSize(1);
  }

  @Test
  void theFormIsAbsentOnASubjectBoundCollection() throws Exception {
    // Feature 098: a subject-bound collection renders no form. Pin: passed vacuously pre-fix (no
    // page rendered a form at all).
    org.jsoup.nodes.Document document = HtmlStructureAsserts.parse(getHtml("/collection/skos/42"));
    assertThat(document.select("form")).isEmpty();
  }

  @Test
  void theFormIsAbsentOnAQueryCollectionWithoutFilterSort() throws Exception {
    // Feature 098: a query collection without the group renders no form. Pin: vacuous pre-fix.
    org.jsoup.nodes.Document document = HtmlStructureAsserts.parse(getHtml(PLAIN_PATH));
    assertThat(document.select("form")).isEmpty();
  }

  @Test
  void theFormControlsHaveAssociatedLabels() throws Exception {
    // Feature 098 (NFR-UI-02, WCAG 1.3.1/3.3.2): explicit labels, and the page passes the shared
    // accessibility assertions. RED pre-fix: no form exists to label.
    MvcResult result = getHtml(PATH);
    org.jsoup.nodes.Document document = HtmlStructureAsserts.parse(result);
    assertThat(document.select("form")).as("the form exists").isNotEmpty();
    HtmlStructureAsserts.assertAccessiblePage(result);
    HtmlStructureAsserts.assertFormLabels(result);
  }

  @Test
  void theFormRendersInTheNegotiatedPageLanguage() throws Exception {
    // Feature 098: the form's own texts are interface texts of the page language; the field labels
    // stay the configured strings in every language.
    org.jsoup.nodes.Document dutch = HtmlStructureAsserts.parse(getHtml(PATH));
    assertThat(dutch.selectFirst("#filter-sort-heading").text()).isEqualTo("Filteren en sorteren");
    assertThat(dutch.selectFirst("form button[type=submit]").text()).isEqualTo("Toepassen");
    org.jsoup.nodes.Document english = HtmlStructureAsserts.parse(getHtml(PATH + "?lang=en"));
    assertThat(english.selectFirst("#filter-sort-heading").text()).isEqualTo("Filter and sort");
    assertThat(english.selectFirst("form button[type=submit]").text()).isEqualTo("Apply");
    assertThat(english.selectFirst("label[for=\"filter-year\"]").text()).isEqualTo("Jaar");
  }

  @Test
  void anUnknownFilterAnswersAFriendlyHtmlErrorForABrowser() throws Exception {
    // Feature 098 (decision 2): a friendly, page-language message — the tenant default is nl.
    mockMvc
        .perform(
            get(PATH + "?_filter.unknown=2024")
                .with(serverName("data.example.org"))
                .accept("text/html"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("text/html"))
        .andExpect(
            content()
                .string(org.hamcrest.Matchers.containsString("Deze lijst biedt die filter niet.")));
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void theFriendlyErrorFollowsTheNegotiatedPageLanguage() throws Exception {
    // Feature 098: the same refusal in English when the page language is negotiated to en.
    mockMvc
        .perform(
            get(PATH + "?_sort=unknown&lang=en")
                .with(serverName("data.example.org"))
                .accept("text/html"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("text/html"))
        .andExpect(
            content()
                .string(
                    org.hamcrest.Matchers.containsString(
                        "This list does not offer that sort field.")));
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void anUnknownSortStillAnswersTheProblemJsonForAMachineClient() throws Exception {
    // Feature 098: the machine contract is unchanged — 400 problem+json with the technical
    // detail. Pin: passed pre-fix too.
    mockMvc
        .perform(
            get(PATH + "?_sort=unknown").with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(
            content().string(org.hamcrest.Matchers.containsString("Unknown sort 'unknown'")));
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void aRepeatedSortAnswersAFriendlyHtmlErrorForABrowser() throws Exception {
    // Feature 098 (decision 1): the friendly message of the repeated sort.
    mockMvc
        .perform(
            get(PATH + "?_sort=date&_sort=label")
                .with(serverName("data.example.org"))
                .accept("text/html"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("text/html"))
        .andExpect(
            content()
                .string(
                    org.hamcrest.Matchers.containsString(
                        "De sortering is meer dan eens meegegeven.")));
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void aRepeatedFilterAnswersAFriendlyHtmlErrorForABrowser() throws Exception {
    mockMvc
        .perform(
            get(PATH + "?_filter.year=2024&_filter.year=2025")
                .with(serverName("data.example.org"))
                .accept("text/html"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("text/html"))
        .andExpect(
            content()
                .string(
                    org.hamcrest.Matchers.containsString(
                        "Die filter is meer dan eens meegegeven.")));
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void anInvalidFilterValueAnswersAFriendlyHtmlErrorForABrowser() throws Exception {
    mockMvc
        .perform(
            get(PATH + "?_filter.year=twintig")
                .with(serverName("data.example.org"))
                .accept("text/html"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("text/html"))
        .andExpect(
            content()
                .string(
                    org.hamcrest.Matchers.containsString(
                        "Die waarde past niet bij het type van het veld.")));
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void aSearchKeywordWithoutSearchEnabledAnswersAFriendlyHtmlErrorForABrowser() throws Exception {
    // Feature 098 (decision 3): the gate's friendly message on the nosearch endpoint.
    mockMvc
        .perform(
            get(NOSEARCH_PATH + "?_search=benzeen")
                .with(serverName("data.example.org"))
                .accept("text/html"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("text/html"))
        .andExpect(
            content()
                .string(
                    org.hamcrest.Matchers.containsString(
                        "Deze lijst biedt geen zoekopdracht op trefwoorden.")));
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void aSearchKeywordOnAnEndpointWithoutFilterSortAnswers400ForAMachineClient() throws Exception {
    // Feature 098: the gate on a query collection without the group; the machine contract is
    // unchanged. Behavioural RED pre-fix: the pre-fix code answered 200 (pass-through).
    mockMvc
        .perform(
            get(PLAIN_PATH + "?_search=benzeen")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void aFilterOnASubjectBoundCollectionAnswersAFriendlyHtmlErrorForABrowser() throws Exception {
    // Feature 098: the reserved-namespace refusal (AC-4.3) gets the friendly page for a browser.
    // Behavioural RED pre-fix: the pre-fix code answered 400 application/problem+json.
    mockMvc
        .perform(
            get("/collection/skos/42?_filter.year=2024")
                .with(serverName("data.example.org"))
                .accept("text/html"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("text/html"))
        .andExpect(
            content()
                .string(
                    org.hamcrest.Matchers.containsString(
                        "Deze lijst biedt geen filteren of sorteren.")));
    assertThat(calls.get()).isEqualTo(0);
  }

  @Test
  void aFilterOnASubjectBoundCollectionStillAnswersTheProblemJsonForAMachineClient()
      throws Exception {
    // Pin: the machine contract on the subject-bound collection is unchanged.
    mockMvc
        .perform(
            get("/collection/skos/42?_filter.year=2024")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
  }

  // ---------------------------------------------------------------------------------------------
  // Feature 099 (ADR 0127): explicit emission order on query collections only.
  // ---------------------------------------------------------------------------------------------

  private static List<RDFTerm> namedMembers(String... iris) {
    SimpleRDF rdf = new SimpleRDF();
    List<RDFTerm> members = new ArrayList<>();
    for (String iri : iris) {
      members.add(rdf.createIRI(iri));
    }
    return members;
  }

  /** Builds a query-page delegate without relying on its hash iteration order. */
  private static Graph emissionPageGraph(List<RDFTerm> members) {
    SimpleRDF rdf = new SimpleRDF();
    Graph graph = rdf.createGraph();
    IRI collection = rdf.createIRI(EMISSION_COLLECTION_URI);
    graph.add(collection, rdf.createIRI(RDFS + "label"), rdf.createLiteral("Emissies", "nl"));
    for (RDFTerm member : members) {
      graph.add(collection, rdf.createIRI(HYDRA + "member"), member);
      if (member instanceof IRI iri) {
        graph.add(
            iri,
            rdf.createIRI(SKOS + "prefLabel"),
            rdf.createLiteral("Label " + iri.getIRIString(), "nl"));
      }
    }
    return graph;
  }

  private static List<String> reversed(List<String> order) {
    List<String> reversed = new ArrayList<>(order);
    Collections.reverse(reversed);
    return reversed;
  }

  private static final Pattern FRESH_BLANK_NODE = Pattern.compile("_:[0-9a-fA-F-]{36}");

  /**
   * Fresh view blank-node labels and top-level {@code @graph} subject order are not emission order
   * and can differ between otherwise equal requests. Canonicalise only those two dimensions; the
   * {@code hydra:member} arrays themselves are deliberately never sorted. More than one distinct
   * blank-node label fails loudly rather than risking that different nodes are collapsed together.
   */
  private static String canonicaliseResponse(String body) {
    Matcher matcher = FRESH_BLANK_NODE.matcher(body);
    Set<String> distinctLabels = new HashSet<>();
    while (matcher.find()) {
      distinctLabels.add(matcher.group());
    }
    assertThat(distinctLabels.size())
        .as("response canonicalisation supports at most one fresh blank-node label")
        .isLessThanOrEqualTo(1);
    String normalised = body.replaceAll(FRESH_BLANK_NODE.pattern(), "_:blank");
    String script = "<script type=\"application/ld+json\">";
    int start = normalised.indexOf(script);
    if (start < 0) {
      return normalised.trim().startsWith("{") ? canonicaliseJson(normalised) : normalised;
    }
    int contentStart = start + script.length();
    int end = normalised.indexOf("</script>", contentStart);
    if (end < 0) {
      return normalised;
    }
    return normalised.substring(0, contentStart)
        + canonicaliseJson(normalised.substring(contentStart, end))
        + normalised.substring(end);
  }

  private static String canonicaliseJson(String json) {
    JsonObject document = Json.createReader(new StringReader(json)).readObject();
    if (!document.containsKey("@graph")) {
      return json;
    }
    List<JsonValue> nodes =
        new ArrayList<>(document.getJsonArray("@graph").getValuesAs(JsonValue.class));
    nodes.sort(
        (left, right) ->
            left.asJsonObject()
                .getString("@id", "")
                .compareTo(right.asJsonObject().getString("@id", "")));
    JsonArrayBuilder graph = Json.createArrayBuilder();
    nodes.forEach(graph::add);
    JsonObjectBuilder canonical = Json.createObjectBuilder();
    document.forEach(
        (key, value) -> canonical.add(key, "@graph".equals(key) ? graph.build() : value));
    return canonical.build().toString();
  }

  private static List<String> htmlMemberUris(MvcResult result) {
    return HtmlStructureAsserts.parse(result).select("main ul li a").eachAttr("href");
  }

  private static List<String> jsonLdMemberIds(MvcResult result) throws Exception {
    JsonObject document =
        Json.createReader(new StringReader(result.getResponse().getContentAsString())).readObject();
    JsonObject collection =
        document.getJsonArray("@graph").stream()
            .map(value -> value.asJsonObject())
            .filter(node -> node.containsKey(HYDRA + "member"))
            .findFirst()
            .orElseThrow();
    return collection.getJsonArray(HYDRA + "member").stream()
        .map(value -> value.asJsonObject().getString("@id"))
        .toList();
  }

  private MvcResult getJsonLd(String url) throws Exception {
    return mockMvc
        .perform(get(url).with(serverName("data.example.org")).accept("application/ld+json"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("application/ld+json"))
        .andReturn();
  }

  private static void useRealService(Graph graph, int ceiling) {
    useCaseOverride.set(
        new GetResourceService((userContext, resource, profile) -> Optional.of(graph), ceiling));
  }

  private static boolean lastTripleIsAMember(Graph graph) {
    Triple last = null;
    for (Triple triple : graph.iterate()) {
      last = triple;
    }
    return last != null && (HYDRA + "member").equals(last.getPredicate().getIRIString());
  }

  /**
   * Keeps every member triple below the real ceiling by making the dropped triple a non-member.
   * This fixture depends on SimpleRDF iteration order and fails loudly if no suffix is found within
   * 20 additions; re-pin it on every JDK/Jena upgrade rather than treating it as portable.
   */
  private static void ensureLastTripleIsNotAMember(Graph graph) {
    SimpleRDF rdf = new SimpleRDF();
    int extra = 0;
    while (lastTripleIsAMember(graph)) {
      graph.add(
          rdf.createIRI(EMISSION_COLLECTION_URI),
          rdf.createIRI(RDFS + "comment"),
          rdf.createLiteral("extra-" + extra++));
      assertThat(extra).as("a non-member suffix triple is found").isLessThan(20);
    }
  }

  @Test
  void theHtmlMembersFollowTheCapturedOrderAndIgnoreAnAbsentMember() throws Exception {
    // Behavioural RED pre-fix: the handler always applies its existing URI sort. The absent entry
    // also exercises the required actual-page-member intersection at the rendering seam.
    Graph delegate = emissionPageGraph(namedMembers(MEMBER_A, MEMBER_B, MEMBER_C));
    queryGraphOverride.set(delegate);
    List<String> baseline = htmlMemberUris(getHtml(PATH));
    assertThat(baseline).containsExactly(MEMBER_A, MEMBER_B, MEMBER_C);
    List<String> expected = reversed(baseline);

    cache.clear();
    List<String> captured = new ArrayList<>();
    captured.add(MEMBER_ABSENT);
    captured.addAll(expected);
    queryGraphOverride.set(new ListPageGraph(delegate, captured));

    assertThat(htmlMemberUris(getHtml(PATH))).containsExactlyElementsOf(expected);
  }

  @Test
  void theJsonLdMembersFollowTheCapturedOrder() throws Exception {
    // Behavioural RED pre-fix: the three-argument writer retains model iteration order. Reversing
    // the observed baseline makes the expected change independent of hash order.
    Graph delegate = emissionPageGraph(namedMembers(MEMBER_A, MEMBER_B, MEMBER_C));
    queryGraphOverride.set(delegate);
    List<String> baseline = jsonLdMemberIds(getJsonLd(PATH));
    assertThat(baseline).hasSize(3);
    List<String> expected = reversed(baseline);

    cache.clear();
    queryGraphOverride.set(new ListPageGraph(delegate, expected));

    assertThat(jsonLdMemberIds(getJsonLd(PATH))).containsExactlyElementsOf(expected);
  }

  @Test
  void theJsonLdSuffixKeepsUnlistedAndBlankNodeMembersInTheirExistingOrder() throws Exception {
    // Behavioural RED pre-fix: no carrier is read. The expected suffix is derived from the real
    // three-argument baseline, not from a newly imposed sort.
    SimpleRDF rdf = new SimpleRDF();
    BlankNode blank = rdf.createBlankNode();
    List<RDFTerm> members = new ArrayList<>(namedMembers(MEMBER_A, MEMBER_B, MEMBER_C));
    members.add(1, blank);
    Graph delegate = emissionPageGraph(members);
    queryGraphOverride.set(delegate);
    List<String> baseline = jsonLdMemberIds(getJsonLd(PATH));
    assertThat(baseline).hasSize(4);
    assertThat(baseline.stream().filter(id -> id.startsWith("_:"))).isNotEmpty();

    String listed = null;
    for (int index = 1; index < baseline.size(); index++) {
      if (!baseline.get(index).startsWith("_:")) {
        listed = baseline.get(index);
        break;
      }
    }
    assertThat(listed).as("a named member outside the baseline prefix").isNotNull();
    List<String> expected = new ArrayList<>();
    expected.add(listed);
    for (String id : baseline) {
      if (!id.equals(listed)) {
        expected.add(id);
      }
    }

    cache.clear();
    queryGraphOverride.set(new ListPageGraph(delegate, List.of(listed)));

    List<String> actual = jsonLdMemberIds(getJsonLd(PATH));
    assertThat(actual).containsExactlyElementsOf(expected);
    assertThat(actual.stream().filter(id -> id.startsWith("_:"))).isNotEmpty();
  }

  @Test
  void theCapturedOrderIsIntersectedWithActualNamedPageMembers() {
    // Compile-level RED pre-fix: the pure handler seam does not exist yet. This direct assertion
    // pins removal of absent and blank-node entries, which final serialisations cannot observe.
    Graph delegate = emissionPageGraph(namedMembers(MEMBER_A, MEMBER_B));
    Graph carrier = new ListPageGraph(delegate, List.of(MEMBER_ABSENT, MEMBER_B, MEMBER_A));
    org.apache.jena.rdf.model.Model model =
        org.apache.jena.rdf.model.ModelFactory.createDefaultModel();
    List<org.apache.jena.rdf.model.Resource> actual = new ArrayList<>();
    actual.add(model.createResource(MEMBER_A));
    actual.add(model.createResource());
    actual.add(model.createResource(MEMBER_B));

    assertThat(CollectionEndpointHandler.memberOrderOf(carrier, actual))
        .containsExactly(MEMBER_B, MEMBER_A);
    assertThat(CollectionEndpointHandler.memberOrderOf(delegate, actual)).isEmpty();
  }

  @Test
  void anAbsentOrEmptyCarrierKeepsTheUngatedOutput() throws Exception {
    // Preservation pin: passed pre-fix and must remain green. Plain and empty-carrier graphs are
    // compared through both candidate formats modulo fresh view blank-node labels; HTML also pins
    // the existing URI order.
    Graph delegate = emissionPageGraph(namedMembers(MEMBER_A, MEMBER_B));
    queryGraphOverride.set(delegate);
    MvcResult plainHtml = getHtml(PATH);
    MvcResult plainJson = getJsonLd(PATH);
    assertThat(htmlMemberUris(plainHtml)).containsExactly(MEMBER_A, MEMBER_B);

    cache.clear();
    queryGraphOverride.set(new ListPageGraph(delegate, List.of()));
    MvcResult emptyHtml = getHtml(PATH);
    MvcResult emptyJson = getJsonLd(PATH);

    assertThat(canonicaliseResponse(emptyHtml.getResponse().getContentAsString()))
        .isEqualTo(canonicaliseResponse(plainHtml.getResponse().getContentAsString()));
    assertThat(canonicaliseResponse(emptyJson.getResponse().getContentAsString()))
        .isEqualTo(canonicaliseResponse(plainJson.getResponse().getContentAsString()));
  }

  @Test
  void aRealOverCeilingServiceDropsTheCarrierAndFallsBack() throws Exception {
    // The within-ceiling half is behavioural RED pre-fix. The over-ceiling comparisons are
    // preservation pins and use the real GetResourceService.capAtCeiling, not a simulated graph.
    Graph delegate = emissionPageGraph(namedMembers(MEMBER_A, MEMBER_B));
    ensureLastTripleIsNotAMember(delegate);
    int size = Math.toIntExact(delegate.size());
    Graph carrier = new ListPageGraph(delegate, List.of(MEMBER_B, MEMBER_A));

    useRealService(carrier, size - 1);
    MvcResult overCarrierHtml = getHtml(PATH);
    MvcResult overCarrierJson = getJsonLd(PATH);
    assertThat(overCarrierHtml.getResponse().getContentAsString())
        .contains(GetResourceService.INCOMPLETE_PREDICATE);
    assertThat(htmlMemberUris(overCarrierHtml)).containsExactly(MEMBER_A, MEMBER_B);

    cache.clear();
    useRealService(delegate, size - 1);
    MvcResult overPlainHtml = getHtml(PATH);
    MvcResult overPlainJson = getJsonLd(PATH);
    assertThat(canonicaliseResponse(overPlainHtml.getResponse().getContentAsString()))
        .isEqualTo(canonicaliseResponse(overCarrierHtml.getResponse().getContentAsString()));
    assertThat(canonicaliseResponse(overPlainJson.getResponse().getContentAsString()))
        .isEqualTo(canonicaliseResponse(overCarrierJson.getResponse().getContentAsString()));

    cache.clear();
    useRealService(carrier, size);
    assertThat(htmlMemberUris(getHtml(PATH))).containsExactly(MEMBER_B, MEMBER_A);
  }

  @Test
  void aSubjectBoundCollectionIgnoresEvenAnEmissionOrderCarrier() throws Exception {
    // Preservation pin: passed pre-fix and must remain green. Even a synthetic carrier on this
    // out-of-scope path may not change either HTML or framed JSON-LD.
    Graph delegate = TestApp.collectionGraph();
    subjectBoundGraphOverride.set(delegate);
    MvcResult plainHtml = getHtml("/collection/skos/42");
    MvcResult plainJson = getJsonLd("/collection/skos/42");

    cache.clear();
    subjectBoundGraphOverride.set(new ListPageGraph(delegate, List.of(MEMBER_B, MEMBER_A)));
    MvcResult carrierHtml = getHtml("/collection/skos/42");
    MvcResult carrierJson = getJsonLd("/collection/skos/42");

    assertThat(htmlMemberUris(carrierHtml)).containsExactly(MEMBER_A, MEMBER_B);
    assertThat(canonicaliseResponse(carrierHtml.getResponse().getContentAsString()))
        .isEqualTo(canonicaliseResponse(plainHtml.getResponse().getContentAsString()));
    assertThat(canonicaliseResponse(carrierJson.getResponse().getContentAsString()))
        .isEqualTo(canonicaliseResponse(plainJson.getResponse().getContentAsString()));
  }
}
