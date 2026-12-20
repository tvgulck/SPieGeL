package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DeploymentInfo;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebConfig;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ContentNegotiationProblemHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ResourceNotFoundHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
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
 * Integration tests for feature 004 part 1: the paged Hydra lists on document URIs (ADR 0015). The
 * tenant declares the large property {@code co:element} and a page size of 2, so a list of three
 * members has two pages. The stub use case answers the profile {@code list} the way the SPARQL side
 * is contracted to: it reads the variables {@code property}/{@code inverse}/{@code page}/{@code
 * pageSize} of the {@link SpResource} and returns the raw page graph — {@code hydra:member} triples
 * (the members with their labels, ordered by IRI) and, when it "fetched" N+1 rows, the marker
 * triple {@code <page> <https://w3id.org/spiegel/ns/hasMore> "true"}.
 */
@SpringBootTest(
    classes = PagedListIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class PagedListIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String DOC = "/doc/organisatie/42";
  private static final String DOCUMENT_URI = BASE + DOC;
  private static final String RESOURCE = BASE + "/id/organisatie/42";
  private static final String LIST = DOCUMENT_URI + "?_property=co:element";
  private static final String LIST_PAGE_2 = LIST + "&_page=2";
  private static final String HYDRA_CONTEXT = BASE + "/context/hydra.jsonld";
  private static final String HYDRAC = "http://www.w3.org/ns/hydra/core#";
  private static final String HAS_MORE = "https://w3id.org/spiegel/ns/hasMore";
  private static final String NOT_FOUND_TYPE = "https://w3id.org/spiegel/problem/not-found";
  private static final String INVALID_REQUEST_TYPE =
      "https://w3id.org/spiegel/problem/invalid-request";

  /** The predicate of the description that matches the large property {@code co:element}. */
  private static final String ELEMENT = "https://data.example.org/ns/co#element";

  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String MEMBER_A = BASE + "/id/element/a";
  private static final String MEMBER_B = BASE + "/id/element/b";
  private static final String MEMBER_C = BASE + "/id/element/c";
  private static final String REFERRING = BASE + "/id/emissie/5";
  private static final String STOF = "http://example.org/stof";

  /** The last {@link SpResource} and profile the stub use case was called with. */
  private static final AtomicReference<SpResource> capturedResource = new AtomicReference<>();

  private static final AtomicReference<Profile> capturedProfile = new AtomicReference<>();

  /** The number of list queries the stub use case answered. */
  private static final AtomicInteger listCalls = new AtomicInteger();

  /** The in-memory cache the document handler serves from. */
  private static final StubDescriptionCache cache = new StubDescriptionCache();

  @Autowired private MockMvc mockMvc;

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    TenantResolver.class,
    TenantFilter.class,
    EndpointRouteRegistrar.class,
    MetricsRecorder.class,
    ResourceNotFoundHandler.class,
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
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}")),
              "/context/v1.jsonld",
              List.of("co:element"),
              List.of("imjv:stof"),
              2,
              java.util.Map.of(
                  "co", "https://data.example.org/ns/co#",
                  "imjv", "https://data.example.org/ns/imjv#"));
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
     * Stub that answers the profile {@code list} with the raw page graph of the contracted list
     * queries, and describes local ids {@code 42} (with a value of the large property {@code
     * co:element}) and {@code 43} (without one); anything else is unknown.
     */
    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        capturedResource.set(spResource);
        capturedProfile.set(profile);
        if (!"42".equals(spResource.localid()) && !"43".equals(spResource.localid())) {
          throw new ResourceNotFoundException(spResource);
        }
        SimpleRDF rdf = new SimpleRDF();
        if ("list".equals(profile.name())) {
          listCalls.incrementAndGet();
          return listGraph(rdf, spResource.variables());
        }
        String resourceUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        Graph graph = rdf.createGraph();
        IRI resource = rdf.createIRI(resourceUri);
        if ("42".equals(spResource.localid())) {
          graph.add(resource, rdf.createIRI(ELEMENT), rdf.createIRI(MEMBER_A));
          graph.add(
              rdf.createIRI(MEMBER_A), rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Element A"));
        }
        graph.add(resource, rdf.createIRI("http://example.org/p"), rdf.createLiteral("value"));
        return graph;
      };
    }

    /**
     * The raw page graph of a list: the members of the page as {@code hydra:member} triples under
     * an arbitrary subject (the handler re-roots them at the collection URI), each with its label,
     * and the {@code hasMore} marker when the "store" fetched N+1 rows.
     */
    private static Graph listGraph(SimpleRDF rdf, Map<String, String> variables) {
      Graph graph = rdf.createGraph();
      IRI page = rdf.createIRI("https://store.example.org/page");
      IRI member = rdf.createIRI(HYDRAC + "member");
      if (variables.containsKey("property")) {
        List<String> all = List.of(MEMBER_A, MEMBER_B, MEMBER_C);
        int pageNumber = Integer.parseInt(variables.get("page"));
        int size = Integer.parseInt(variables.get("pageSize"));
        int from = (pageNumber - 1) * size;
        int fetched = Math.min(size + 1, all.size() - from); // the store fetches N+1 rows
        for (int i = from; i < from + Math.min(fetched, size); i++) {
          graph.add(page, member, rdf.createIRI(all.get(i)));
          graph.add(
              rdf.createIRI(all.get(i)),
              rdf.createIRI(RDFS_LABEL),
              rdf.createLiteral(
                  "Element " + all.get(i).substring(all.get(i).lastIndexOf('/') + 1)));
        }
        if (fetched > size) {
          graph.add(page, rdf.createIRI(HAS_MORE), rdf.createLiteral("true"));
        }
      } else if (variables.containsKey("inverse")) {
        // _inverse=<predicate>: the resources that refer through it.
        graph.add(page, member, rdf.createIRI(REFERRING));
        graph.add(
            rdf.createIRI(REFERRING), rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Emissie 5"));
      } else {
        // Bare _inverse: the overview of incoming predicates, with a count each.
        IRI predicate = rdf.createIRI(STOF);
        graph.add(page, member, predicate);
        graph.add(
            predicate,
            rdf.createIRI(HYDRAC + "totalItems"),
            rdf.createLiteral("3", rdf.createIRI("http://www.w3.org/2001/XMLSchema#integer")));
      }
      return graph;
    }
  }

  @BeforeEach
  void resetStubs() {
    capturedResource.set(null);
    capturedProfile.set(null);
    listCalls.set(0);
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
  private Model getTurtle(MockMvc mockMvc, String path, String... params) throws Exception {
    var request = get(path).with(serverName("data.example.org")).accept("text/turtle");
    for (int i = 0; i < params.length; i += 2) {
      request = request.queryParam(params[i], params[i + 1]);
    }
    String body =
        mockMvc
            .perform(request)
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

  /** The URI of the single object of {@code subject predicate ?o}. */
  private static String objectUri(Model model, Resource subject, String localName) {
    return model
        .listStatements(subject, model.createProperty(HYDRAC, localName), (RDFNode) null)
        .next()
        .getObject()
        .asResource()
        .getURI();
  }

  /** The members of the collection, in the order the page lists them. */
  private static List<String> membersOf(Model model, Resource collection) {
    return model
        .listStatements(collection, model.createProperty(HYDRAC, "member"), (RDFNode) null)
        .mapWith(statement -> statement.getObject().asResource().getURI())
        .toList();
  }

  /** The single {@code hydra:PartialCollectionView} of the page. */
  private static Resource viewOf(Model model) {
    return model
        .listResourcesWithProperty(RDF.type, model.createResource(HYDRAC + "PartialCollectionView"))
        .next();
  }

  @Test
  void firstPageOfALargePropertyIsAHydraCollectionWithMembersLabelsAndNext() throws Exception {
    // ADR 0015, decisions 1-3, 6 and 7: ?_property=co:element on the document URI gives 200 with a
    // hydra:Collection at the list URI, the members of the page ordered by IRI with their labels,
    // and a PartialCollectionView with first and next (the store fetched N+1 rows).
    Model model = getTurtle(mockMvc, DOC, "_property", "co:element");
    Resource collection = model.createResource(LIST);
    assertThat(model.contains(collection, RDF.type, model.createResource(HYDRAC + "Collection")))
        .isTrue();
    assertThat(membersOf(model, collection)).containsExactlyInAnyOrder(MEMBER_A, MEMBER_B);
    assertThat(
            model
                .listObjectsOfProperty(
                    model.createResource(MEMBER_A), model.createProperty(RDFS_LABEL))
                .hasNext())
        .isTrue();
    Resource view = viewOf(model);
    assertThat(model.contains(collection, model.createProperty(HYDRAC, "view"), view)).isTrue();
    assertThat(objectUri(model, view, "first")).isEqualTo(LIST);
    assertThat(objectUri(model, view, "next")).isEqualTo(LIST + "&_page=2");
    assertThat(
            model
                .listStatements(view, model.createProperty(HYDRAC, "previous"), (RDFNode) null)
                .hasNext())
        .isFalse();
    // The hasMore marker of the store is consumed, not rendered.
    assertThat(model.listStatements(null, model.createProperty(HAS_MORE), (RDFNode) null).hasNext())
        .isFalse();
    // The use case was called with the profile "list" and the list variables (the SPARQL-side
    // contract).
    assertThat(capturedProfile.get().name()).isEqualTo("list");
    Map<String, String> variables = capturedResource.get().variables();
    assertThat(variables.get("property")).isEqualTo(ELEMENT);
    assertThat(variables.get("page")).isEqualTo("1");
    assertThat(variables.get("pageSize")).isEqualTo("2");
    assertThat(variables.get("collection")).isEqualTo(LIST);
    assertThat(variables).doesNotContainKey("inverse");
  }

  @Test
  void secondPageHasPreviousAndNoNextOnTheLastPage() throws Exception {
    // ADR 0015, decision 2: page 2 holds the remaining member, links back with hydra:previous and
    // first, and has no hydra:next, because the store signalled no more rows.
    Model model = getTurtle(mockMvc, DOC, "_property", "co:element", "_page", "2");
    Resource collection = model.createResource(LIST_PAGE_2);
    assertThat(model.contains(collection, RDF.type, model.createResource(HYDRAC + "Collection")))
        .isTrue();
    assertThat(membersOf(model, collection)).containsExactlyInAnyOrder(MEMBER_C);
    Resource view = viewOf(model);
    assertThat(objectUri(model, view, "first")).isEqualTo(LIST);
    assertThat(objectUri(model, view, "previous")).isEqualTo(LIST);
    assertThat(
            model
                .listStatements(view, model.createProperty(HYDRAC, "next"), (RDFNode) null)
                .hasNext())
        .isFalse();
    assertThat(capturedResource.get().variables().get("page")).isEqualTo("2");
  }

  @Test
  void propertyThatIsNotLargeGivesThe404Problem() throws Exception {
    // ADR 0015, decision 4: _property is answered only for properties the tenant declares large;
    // any other property is part of the description and gets the 404 problem, without a query.
    mockMvc
        .perform(
            get(DOC)
                .with(serverName("data.example.org"))
                .queryParam("_property", "ex:other")
                .accept("text/turtle"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(NOT_FOUND_TYPE));
    assertThat(listCalls.get()).isZero();
  }

  @Test
  void listOfAnUnknownResourceGivesThe404Problem() throws Exception {
    mockMvc
        .perform(
            get("/doc/organisatie/999")
                .with(serverName("data.example.org"))
                .queryParam("_property", "co:element")
                .accept("text/turtle"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(NOT_FOUND_TYPE));
  }

  @Test
  void bareInverseGivesTheOverviewOfIncomingPredicatesWithCounts() throws Exception {
    // ADR 0015, decision 3: bare ?_inverse lists the incoming predicates, each with its count.
    Model model = getTurtle(mockMvc, DOC, "_inverse", "");
    Resource collection = model.createResource(DOCUMENT_URI + "?_inverse");
    assertThat(model.contains(collection, RDF.type, model.createResource(HYDRAC + "Collection")))
        .isTrue();
    assertThat(membersOf(model, collection)).containsExactlyInAnyOrder(STOF);
    assertThat(
            model
                .listObjectsOfProperty(
                    model.createResource(STOF), model.createProperty(HYDRAC, "totalItems"))
                .next()
                .asLiteral()
                .getInt())
        .isEqualTo(3);
    assertThat(capturedResource.get().variables()).doesNotContainKey("inverse");
  }

  @Test
  void inverseWithAPredicateGivesTheReferringResources() throws Exception {
    // ADR 0015, decision 3: ?_inverse=imjv:stof lists the resources that refer through the
    // predicate.
    Model model = getTurtle(mockMvc, DOC, "_inverse", "imjv:stof");
    Resource collection = model.createResource(DOCUMENT_URI + "?_inverse=imjv:stof");
    assertThat(membersOf(model, collection)).containsExactlyInAnyOrder(REFERRING);
    assertThat(capturedResource.get().variables().get("inverse"))
        .isEqualTo("https://data.example.org/ns/imjv#stof");
  }

  @Test
  void framedJsonLdOfAListUsesTheFixedHydraContext() throws Exception {
    // ADR 0015, decision 10: the @context of a list is the fixed context at the tenant's base plus
    // /context/hydra.jsonld, not the tenant's description context; the collection is the first
    // object of the @graph.
    MvcResult result =
        mockMvc
            .perform(
                get(DOC)
                    .with(serverName("data.example.org"))
                    .queryParam("_property", "co:element")
                    .accept("application/ld+json"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/ld+json"))
            .andReturn();
    JsonObject document =
        Json.createReader(new StringReader(result.getResponse().getContentAsString())).readObject();
    assertThat(document.getString("@context")).isEqualTo(HYDRA_CONTEXT);
    JsonArray graph = document.getJsonArray("@graph");
    assertThat(graph.getJsonObject(0).getString("@id")).isEqualTo(LIST);
    assertThat(graph.getJsonObject(0).getJsonArray(HYDRAC + "member")).hasSize(2);

    // The .jsonld suffix on a list request keeps the list parameters and serves the same document.
    MvcResult suffixed =
        mockMvc
            .perform(
                get(DOC + ".jsonld")
                    .with(serverName("data.example.org"))
                    .queryParam("_property", "co:element"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/ld+json"))
            .andReturn();
    JsonObject suffixedDocument =
        Json.createReader(new StringReader(suffixed.getResponse().getContentAsString()))
            .readObject();
    assertThat(suffixedDocument.getString("@context")).isEqualTo(HYDRA_CONTEXT);
    assertThat(suffixedDocument.getJsonArray("@graph").getJsonObject(0).getString("@id"))
        .isEqualTo(LIST);
  }

  @Test
  void descriptionLinksToItsListsWithHydraView() throws Exception {
    // ADR 0015, decision 5: a description that holds values of a large property links from the
    // document to the list URI with hydra:view.
    Model model = getTurtle(mockMvc, DOC);
    assertThat(
            model.contains(
                model.createResource(DOCUMENT_URI),
                model.createProperty(HYDRAC, "view"),
                model.createResource(LIST)))
        .isTrue();
    // A description without values of a large property gets no such link.
    Model other = getTurtle(mockMvc, "/doc/organisatie/43");
    assertThat(
            other
                .listStatements(null, other.createProperty(HYDRAC, "view"), (RDFNode) null)
                .hasNext())
        .isFalse();
  }

  @Test
  void listsKeepCachingETag304AlternatesAndCors() throws Exception {
    // ADR 0015, decision 9 and ADR 0020: a list follows the same flow as a description — the second
    // identical GET is served from the cache, every 200 carries the weak ETag and Cache-Control,
    // and a matching If-None-Match is answered with 304 without a query.
    getTurtle(mockMvc, DOC, "_property", "co:element");
    getTurtle(mockMvc, DOC, "_property", "co:element");
    assertThat(listCalls.get()).isEqualTo(1);

    MvcResult page1 =
        mockMvc
            .perform(
                get(DOC)
                    .with(serverName("data.example.org"))
                    .queryParam("_property", "co:element")
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(
                header().string(HttpHeaders.CACHE_CONTROL, "public, max-age=0, must-revalidate"))
            .andReturn();
    String etag1 = page1.getResponse().getHeader(HttpHeaders.ETAG);
    assertThat(etag1).matches("W/\"[0-9a-f]{16}\"");
    // The list parameters are part of the cache key profile, so another page has another tag.
    MvcResult page2 =
        mockMvc
            .perform(
                get(DOC)
                    .with(serverName("data.example.org"))
                    .queryParam("_property", "co:element")
                    .queryParam("_page", "2")
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String etag2 = page2.getResponse().getHeader(HttpHeaders.ETAG);
    assertThat(etag2).isNotEqualTo(etag1);
    assertThat(listCalls.get()).isEqualTo(2);

    // A matching If-None-Match gives 304 with the same tag and no body, without a query.
    MvcResult notModified =
        mockMvc
            .perform(
                get(DOC)
                    .with(serverName("data.example.org"))
                    .queryParam("_property", "co:element")
                    .accept("text/turtle")
                    .header(HttpHeaders.IF_NONE_MATCH, etag1))
            .andExpect(status().isNotModified())
            .andExpect(header().string(HttpHeaders.ETAG, etag1))
            .andReturn();
    assertThat(notModified.getResponse().getContentAsString()).isEmpty();
    assertThat(listCalls.get()).isEqualTo(2);

    // CORS, the format alternates with the list parameters, and Vary/Content-Location of an
    // Accept-negotiated response all keep working for a list.
    assertThat(page1.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
        .isEqualTo("*");
    assertThat(page1.getResponse().getHeaders(HttpHeaders.LINK))
        .contains(
            "<"
                + BASE
                + DOC
                + ".ttl?_property=co:element>; rel=\"alternate\"; type=\"text/turtle\"");
    assertThat(page1.getResponse().getHeader(HttpHeaders.VARY)).isEqualTo(HttpHeaders.ACCEPT);
    assertThat(page1.getResponse().getHeader(HttpHeaders.CONTENT_LOCATION))
        .isEqualTo(BASE + DOC + ".ttl?_property=co:element");
  }

  @Test
  void invalidListParametersGiveThe400Problem() throws Exception {
    // A _page that is not a positive integer, _property combined with _inverse, and an _inverse
    // value that is no prefixed name are all a 400 invalid-request problem.
    for (String[] params :
        List.of(
            new String[][] {
              {"_property", "co:element", "_page", "abc"},
              {"_property", "co:element", "_page", "0"},
              {"_property", "co:element", "_inverse", "imjv:stof"},
              {"_inverse", "no-colon"}
            })) {
      var request = get(DOC).with(serverName("data.example.org")).accept("text/turtle");
      for (int i = 0; i < params.length; i += 2) {
        request = request.queryParam(params[i], params[i + 1]);
      }
      mockMvc
          .perform(request)
          .andExpect(status().isBadRequest())
          .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
          .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE));
    }
    assertThat(listCalls.get()).isZero();
  }
}
