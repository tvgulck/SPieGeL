package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DeploymentInfo;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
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
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.vocabulary.RDF;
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
 * Integration tests for feature 042 (FR-EP-06): a {@code collection} endpoint with its own
 * configured {@code query} lists the query's results as a paged {@code hydra:Collection}, not one
 * subject's members. The path has no resource template; the listing runs as the profile {@code
 * list} with the paging window of ADR 0015 derived from {@code _page} and the tenant's page size,
 * like the paged lists of a document endpoint. Next to it a subject-bound collection endpoint keeps
 * working unchanged (feature 022).
 */
@SpringBootTest(
    classes = QueryCollectionIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class QueryCollectionIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String PATH = "/collection/all";

  /** The list URI of the first page: the request URI, without a query string. */
  private static final String COLLECTION_URI = BASE + PATH;

  private static final String MEMBER_A = BASE + "/id/skos/a";
  private static final String MEMBER_B = BASE + "/id/skos/b";
  private static final String MEMBER_C = BASE + "/id/skos/c";
  private static final String HYDRA = "http://www.w3.org/ns/hydra/core#";
  private static final String SKOS = "http://www.w3.org/2004/02/skos/core#";
  private static final String RDFS = "http://www.w3.org/2000/01/rdf-schema#";
  private static final String HAS_MORE = "https://w3id.org/spiegel/ns/hasMore";

  /**
   * The configured query of the query collection; the bootstrap serves it as profile {@code list}.
   */
  private static final String QUERY =
      "CONSTRUCT { ?collection <http://www.w3.org/ns/hydra/core#member> ?member } WHERE { ?member"
          + " a <http://www.w3.org/2004/02/skos/core#Concept> }";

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
                  // FR-EP-06 (feature 042): a collection endpoint with its own query and no
                  // resource template.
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
                      null,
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
              Map.of(),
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
     * Stub that answers the query collection with the page graph its configured query would return
     * — the profile must be {@code list} and the paging variables must be there — and describes the
     * subject-bound collection {@code 42} with two {@code skos:member} members.
     */
    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        capturedResource.set(spResource);
        capturedProfile.set(profile);
        calls.incrementAndGet();
        if (("example:" + PATH).equals(spResource.configid())) {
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

    /**
     * The page graph of the configured query: page 1 holds members A and B and the has-more marker,
     * page 2 holds member C and no marker. The members hang on the {@code collection} variable,
     * like the list templates of ADR 0015 emit them.
     */
    private static Graph pageGraph(SpResource spResource) {
      SimpleRDF rdf = new SimpleRDF();
      Graph graph = rdf.createGraph();
      String page = spResource.variables().get("page");
      IRI collection = rdf.createIRI(spResource.variables().get("collection"));
      graph.add(
          collection, rdf.createIRI(RDFS + "label"), rdf.createLiteral("Alle concepten", "nl"));
      if ("2".equals(page)) {
        graph.add(collection, rdf.createIRI(HYDRA + "member"), rdf.createIRI(MEMBER_C));
        graph.add(
            rdf.createIRI(MEMBER_C),
            rdf.createIRI(SKOS + "prefLabel"),
            rdf.createLiteral("Lid C", "nl"));
        return graph;
      }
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

  /** Performs a {@code GET} that must give {@code 200} Turtle and parses the body into a model. */
  private Model getTurtle(String path) throws Exception {
    String body =
        mockMvc
            .perform(get(path).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    Model model = ModelFactory.createDefaultModel();
    RDFDataMgr.read(
        model, new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)), Lang.TURTLE);
    return model;
  }

  /** The IRIs of the {@code hydra:member} objects of the collection at the given URI. */
  private static List<String> membersOf(Model model, String collectionUri) {
    return model
        .listStatements(
            model.createResource(collectionUri),
            model.createProperty(HYDRA, "member"),
            (RDFNode) null)
        .mapWith(statement -> statement.getObject().asResource().getURI())
        .toList();
  }

  /**
   * FR-CN-09 (feature 047): the HEAD answer of a GET carries the GET's {@code Content-Length} and
   * an empty body.
   *
   * @param url the request URI, without query parameters
   * @param accept the {@code Accept} header of both requests, or {@code null} for none
   */
  private void assertHeadCarriesTheGetContentLengthAndAnEmptyBody(String url, String accept)
      throws Exception {
    var getRequest = get(url).with(serverName("data.example.org"));
    var headRequest = head(url).with(serverName("data.example.org"));
    if (accept != null) {
      getRequest = getRequest.header(HttpHeaders.ACCEPT, accept);
      headRequest = headRequest.header(HttpHeaders.ACCEPT, accept);
    }
    MvcResult get = mockMvc.perform(getRequest).andExpect(status().isOk()).andReturn();
    String getContentLength = get.getResponse().getHeader(HttpHeaders.CONTENT_LENGTH);
    assertThat(getContentLength).as("GET %s carries a Content-Length", url).isNotNull();
    assertThat(get.getResponse().getContentAsByteArray().length)
        .as("the GET body of %s is as long as its Content-Length", url)
        .isEqualTo(Long.parseLong(getContentLength));
    MvcResult head =
        mockMvc
            .perform(headRequest)
            .andExpect(status().isOk())
            .andExpect(content().string(""))
            .andReturn();
    assertThat(head.getResponse().getHeader(HttpHeaders.CONTENT_LENGTH))
        .as("HEAD %s carries the Content-Length of its GET", url)
        .isEqualTo(getContentLength);
    assertThat(head.getResponse().getContentAsByteArray())
        .as("the HEAD body of %s is empty", url)
        .isEmpty();
  }

  @Test
  void firstPageListsTheQueryResultsAsAHydraCollectionAtTheRequestUri() throws Exception {
    // FR-EP-06 (feature 042): the answer is the page graph rendered as a hydra:Collection at the
    // list URI, with the view of ADR 0015; the has-more marker is consumed into hydra:next.
    Model model = getTurtle(PATH);
    Resource collection = model.createResource(COLLECTION_URI);
    assertThat(model.contains(collection, RDF.type, model.createResource(HYDRA + "Collection")))
        .isTrue();
    assertThat(membersOf(model, COLLECTION_URI)).containsExactly(MEMBER_A, MEMBER_B);
    Resource view =
        model
            .listStatements(collection, model.createProperty(HYDRA + "view"), (RDFNode) null)
            .next()
            .getObject()
            .asResource();
    assertThat(
            model.contains(
                view, model.createProperty(HYDRA + "first"), model.createResource(COLLECTION_URI)))
        .isTrue();
    assertThat(
            model.contains(
                view,
                model.createProperty(HYDRA + "next"),
                model.createResource(COLLECTION_URI + "?_page=2")))
        .isTrue();
    assertThat(model.contains(view, model.createProperty(HYDRA + "previous"), (RDFNode) null))
        .isFalse();
    // The store's has-more marker is consumed by the rendering, not served.
    assertThat(model.contains(null, model.createProperty(HAS_MORE), (RDFNode) null)).isFalse();

    // The listing ran as the profile "list" with the paging variables of ADR 0015, on the
    // endpoint's own key; there is no subject resource, so the request URI stands in.
    assertThat(capturedProfile.get().name()).isEqualTo("list");
    SpResource spResource = capturedResource.get();
    assertThat(spResource.configid()).isEqualTo("example:" + PATH);
    assertThat(spResource.resourceType()).isEqualTo("collection");
    assertThat(spResource.namespace()).isEqualTo(BASE);
    assertThat(spResource.pad()).isEqualTo("/collection");
    assertThat(spResource.localid()).isEqualTo("all");
    assertThat(spResource.variables())
        .containsEntry("collection", COLLECTION_URI)
        .containsEntry("page", "1")
        .containsEntry("pageSize", String.valueOf(TenantConfiguration.DEFAULT_PAGE_SIZE));
  }

  @Test
  void secondPageListsTheNextMembersWithPreviousAndNoNext() throws Exception {
    // ADR 0015, decision 7: ?_page=2 picks the second page; the view links back to the first
    // page and forward only when the store signalled more rows.
    Model model = getTurtle(PATH + "?_page=2");
    String collectionUri = COLLECTION_URI + "?_page=2";
    assertThat(membersOf(model, collectionUri)).containsExactly(MEMBER_C);
    Resource collection = model.createResource(collectionUri);
    Resource view =
        model
            .listStatements(collection, model.createProperty(HYDRA + "view"), (RDFNode) null)
            .next()
            .getObject()
            .asResource();
    assertThat(
            model.contains(
                view, model.createProperty(HYDRA + "first"), model.createResource(COLLECTION_URI)))
        .isTrue();
    assertThat(
            model.contains(
                view,
                model.createProperty(HYDRA + "previous"),
                model.createResource(COLLECTION_URI)))
        .isTrue();
    assertThat(model.contains(view, model.createProperty(HYDRA + "next"), (RDFNode) null))
        .isFalse();
    assertThat(capturedResource.get().variables())
        .containsEntry("collection", collectionUri)
        .containsEntry("page", "2");
  }

  @Test
  void pageLinksAndAlternateUrlsCarryThePageParameter() throws Exception {
    // AC-3.9: the alternate links of a page point at the same page in the other formats.
    MvcResult result =
        mockMvc
            .perform(
                get(PATH + "?_page=2").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getHeaders(HttpHeaders.LINK).toString())
        .contains("<" + COLLECTION_URI + ".ttl?_page=2>")
        .contains("<" + COLLECTION_URI + ".html?_page=2>");
  }

  @Test
  void rendersTheQueryCollectionPageAsHtmlWithItsMembersAsLinks() throws Exception {
    // FR-HTML-05: as HTML the answer is a page with the collection's label — the query may emit
    // one — and its members as links.
    MvcResult result =
        mockMvc
            .perform(get(PATH).with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .contains("<h1>Alle concepten</h1>")
        .contains("<a href=\"" + MEMBER_A + "\">Lid A</a>")
        .contains("<a href=\"" + MEMBER_B + "\">Lid B</a>");
  }

  @Test
  void cachesEachPageUnderItsOwnKeyAndRevalidatesWithTheETag() throws Exception {
    // ADR 0020: the cache key and the entity tag differ per page, so page 2 is not served from
    // page 1's entry, and a matching If-None-Match is answered with 304 without a query.
    getTurtle(PATH);
    getTurtle(PATH);
    assertThat(calls.get()).isEqualTo(1);
    getTurtle(PATH + "?_page=2");
    assertThat(calls.get()).isEqualTo(2);

    MvcResult first =
        mockMvc
            .perform(get(PATH).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String etag = first.getResponse().getHeader(HttpHeaders.ETAG);
    mockMvc
        .perform(
            get(PATH)
                .with(serverName("data.example.org"))
                .accept("text/turtle")
                .header(HttpHeaders.IF_NONE_MATCH, etag))
        .andExpect(status().isNotModified())
        .andExpect(header().string(HttpHeaders.ETAG, etag));
    assertThat(calls.get()).isEqualTo(2);
  }

  @Test
  void anInvalidPageParameterGivesThe400Problem() throws Exception {
    // ADR 0015, decision 3: _page must be a positive integer.
    mockMvc
        .perform(
            get(PATH + "?_page=abc").with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void theSubjectBoundCollectionNextToItKeepsWorkingUnchanged() throws Exception {
    // Feature 022 (FR-HTML-05): a collection endpoint without a query still serves the subject's
    // description plus its skos:member members as a hydra:Collection at the request URI, through
    // the negotiated profile, not the list profile.
    Model model = getTurtle("/collection/skos/42");
    String requestUri = BASE + "/collection/skos/42";
    assertThat(membersOf(model, requestUri)).containsExactly(MEMBER_A, MEMBER_B);
    // The description itself keeps its skos:member triples.
    assertThat(
            model.contains(
                model.createResource(BASE + "/id/skos/42"),
                model.createProperty(SKOS + "member"),
                model.createResource(MEMBER_A)))
        .isTrue();
    assertThat(capturedProfile.get().name()).isEqualTo("default");
    assertThat(capturedResource.get().configid()).isEqualTo("example:/collection/{concept}/{id}");
  }

  @Test
  void headCarriesTheGetContentLengthAndAnEmptyBody() throws Exception {
    // FR-CN-09 (feature 047): a HEAD on the query collection answers the Content-Length of the
    // GET — as an RDF graph, as framed JSON-LD and as an HTML page — and an empty body; the
    // subject-bound collection next to it does the same.
    assertHeadCarriesTheGetContentLengthAndAnEmptyBody(PATH, "text/turtle");
    assertHeadCarriesTheGetContentLengthAndAnEmptyBody(PATH, "application/ld+json");
    assertHeadCarriesTheGetContentLengthAndAnEmptyBody(PATH, "text/html");
    assertHeadCarriesTheGetContentLengthAndAnEmptyBody("/collection/skos/42", "text/turtle");
  }
}
