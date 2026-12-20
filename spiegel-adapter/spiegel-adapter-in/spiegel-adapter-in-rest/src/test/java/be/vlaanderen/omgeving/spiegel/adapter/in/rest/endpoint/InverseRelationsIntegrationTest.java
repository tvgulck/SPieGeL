package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Integration tests for feature 023 (FR-HTML-05): the inverse relations on document pages. The
 * tenant declares the predicates {@code imjv:stof} and {@code skos:broader} as inverse-able and a
 * page size of 2, so the three resources that refer through {@code imjv:stof} fill two pages. The
 * stub use case answers the profile {@code list} the way the SPARQL side is contracted to: it reads
 * the variables {@code inverse}/{@code page}/{@code pageSize} of the {@link SpResource} and returns
 * the raw page graph — {@code hydra:member} triples (the referring resources with their labels,
 * ordered by IRI) and, when it "fetched" N+1 rows, the marker triple {@code <page>
 * <https://w3id.org/spiegel/ns/hasMore> "true"}; the bare {@code _inverse} overview carries per
 * incoming predicate {@code hydra:totalItems} when the count is exact and the has-more marker when
 * it ran into the ceiling.
 */
@SpringBootTest(
    classes = InverseRelationsIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class InverseRelationsIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String DOC = "/doc/organisatie/42";
  private static final String DOCUMENT_URI = BASE + DOC;
  private static final String INVERSE_LIST = DOCUMENT_URI + "?_inverse=imjv:stof";
  private static final String INVERSE_LIST_PAGE_2 = INVERSE_LIST + "&_page=2";
  private static final String HYDRAC = "http://www.w3.org/ns/hydra/core#";
  private static final String HAS_MORE = "https://w3id.org/spiegel/ns/hasMore";
  private static final String NOT_FOUND_TYPE = "https://w3id.org/spiegel/problem/not-found";

  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String STOF = "https://data.example.org/ns/imjv#stof";
  private static final String BROADER = "http://www.w3.org/2004/02/skos/core#broader";
  private static final String REFERRING_A = BASE + "/id/emissie/1";
  private static final String REFERRING_B = BASE + "/id/emissie/2";
  private static final String REFERRING_C = BASE + "/id/emissie/3";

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
              null,
              List.of(),
              List.of("imjv:stof", "skos:broader"),
              2,
              Map.of(
                  "co", "https://data.example.org/ns/co#",
                  "imjv", "https://data.example.org/ns/imjv#",
                  "skos", "http://www.w3.org/2004/02/skos/core#"));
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
     * queries, and describes local ids {@code 42} (with incoming relations) and {@code 43} (without
     * any); anything else is unknown.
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
          return listGraph(rdf, spResource);
        }
        String resourceUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        Graph graph = rdf.createGraph();
        IRI resource = rdf.createIRI(resourceUri);
        graph.add(
            resource,
            rdf.createIRI(RDFS_LABEL),
            rdf.createLiteral("42".equals(spResource.localid()) ? "Benzeen" : "Zonder relaties"));
        graph.add(resource, rdf.createIRI("http://example.org/p"), rdf.createLiteral("value"));
        return graph;
      };
    }

    /**
     * The raw page graph of a list: for {@code _inverse=<predicate>} the referring resources of the
     * page as {@code hydra:member} triples under an arbitrary subject (the handler re-roots them at
     * the collection URI), each with its label, and the {@code hasMore} marker when the "store"
     * fetched N+1 rows; for the bare {@code _inverse} overview, per incoming predicate a member
     * with {@code hydra:totalItems} when the count is exact and the has-more marker when it ran
     * into the ceiling. A resource without incoming relations answers an empty graph, which the
     * repository reports as not found.
     */
    private static Graph listGraph(SimpleRDF rdf, SpResource spResource) {
      Map<String, String> variables = spResource.variables();
      Graph graph = rdf.createGraph();
      IRI page = rdf.createIRI("https://store.example.org/page");
      IRI member = rdf.createIRI(HYDRAC + "member");
      String inverse = variables.get("inverse");
      if (inverse != null && !inverse.isBlank()) {
        List<String> all =
            STOF.equals(inverse)
                ? List.of(REFERRING_A, REFERRING_B, REFERRING_C)
                : List.of(REFERRING_A);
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
                  "Emissie " + all.get(i).substring(all.get(i).lastIndexOf('/') + 1)));
        }
        if (fetched > size) {
          graph.add(page, rdf.createIRI(HAS_MORE), rdf.createLiteral("true"));
        }
      } else {
        if ("43".equals(spResource.localid())) {
          // No incoming relations: the empty graph of the store is reported as not found.
          throw new ResourceNotFoundException(spResource);
        }
        IRI stof = rdf.createIRI(STOF);
        graph.add(page, member, stof);
        graph.add(
            stof,
            rdf.createIRI(HYDRAC + "totalItems"),
            rdf.createLiteral("3", rdf.createIRI("http://www.w3.org/2001/XMLSchema#integer")));
        IRI broader = rdf.createIRI(BROADER);
        graph.add(page, member, broader);
        graph.add(broader, rdf.createIRI(HAS_MORE), rdf.createLiteral("true"));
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

  /** The URI of the single object of {@code subject hydra:localName ?o}. */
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
  void inverseListIsAHydraCollectionWithTheReferringResources() throws Exception {
    // FR-HTML-05, ADR 0015 decisions 1-3 and 6-7: ?_inverse=imjv:stof on the document URI gives
    // 200 with a hydra:Collection at the list URI, the referring resources of the page ordered by
    // IRI with their labels, and a PartialCollectionView with first and next (the store fetched
    // N+1 rows).
    Model model = getTurtle(mockMvc, DOC, "_inverse", "imjv:stof");
    Resource collection = model.createResource(INVERSE_LIST);
    assertThat(model.contains(collection, RDF.type, model.createResource(HYDRAC + "Collection")))
        .isTrue();
    assertThat(membersOf(model, collection)).containsExactly(REFERRING_A, REFERRING_B);
    assertThat(
            model
                .listObjectsOfProperty(
                    model.createResource(REFERRING_A), model.createProperty(RDFS_LABEL))
                .hasNext())
        .isTrue();
    Resource view = viewOf(model);
    assertThat(objectUri(model, view, "first")).isEqualTo(INVERSE_LIST);
    assertThat(objectUri(model, view, "next")).isEqualTo(INVERSE_LIST_PAGE_2);
    assertThat(
            model
                .listStatements(view, model.createProperty(HYDRAC, "previous"), (RDFNode) null)
                .hasNext())
        .isFalse();
    // The hasMore marker of the store is consumed, not rendered.
    assertThat(model.listStatements(null, model.createProperty(HAS_MORE), (RDFNode) null).hasNext())
        .isFalse();
    // The use case was called with the profile "list" and the list variables (the SPARQL-side
    // contract): the inverse predicate expanded to its full IRI, the paging window and the list
    // URI.
    assertThat(capturedProfile.get().name()).isEqualTo("list");
    Map<String, String> variables = capturedResource.get().variables();
    assertThat(variables.get("inverse")).isEqualTo(STOF);
    assertThat(variables.get("page")).isEqualTo("1");
    assertThat(variables.get("pageSize")).isEqualTo("2");
    assertThat(variables.get("collection")).isEqualTo(INVERSE_LIST);
    assertThat(variables).doesNotContainKey("property");
  }

  @Test
  void secondPageOfAnInverseListHasPreviousAndNoNext() throws Exception {
    // ADR 0015, decision 2: page 2 holds the remaining referring resource, links back with
    // hydra:previous and first, and has no hydra:next, because the store signalled no more rows.
    Model model = getTurtle(mockMvc, DOC, "_inverse", "imjv:stof", "_page", "2");
    Resource collection = model.createResource(INVERSE_LIST_PAGE_2);
    assertThat(model.contains(collection, RDF.type, model.createResource(HYDRAC + "Collection")))
        .isTrue();
    assertThat(membersOf(model, collection)).containsExactly(REFERRING_C);
    Resource view = viewOf(model);
    assertThat(objectUri(model, view, "first")).isEqualTo(INVERSE_LIST);
    assertThat(objectUri(model, view, "previous")).isEqualTo(INVERSE_LIST);
    assertThat(
            model
                .listStatements(view, model.createProperty(HYDRAC, "next"), (RDFNode) null)
                .hasNext())
        .isFalse();
    assertThat(capturedResource.get().variables().get("page")).isEqualTo("2");
  }

  @Test
  void htmlDocumentPageShowsEachInverseRelationWithABoundedCountAndLink() throws Exception {
    // FR-HTML-05: the HTML document page shows, per predicate the tenant declares inverse-able,
    // the bounded count of the referring resources and the link to the paged list. The counts come
    // from the cached overview graph of the bare _inverse list: an exact hydra:totalItems, or
    // "more than 1000" when the count ran into the ceiling (ADR 0015, decision 8).
    MvcResult result =
        mockMvc
            .perform(get(DOC).with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .contains("href=\"" + INVERSE_LIST + "\"")
        .contains(">imjv:stof</a>")
        .contains("<span>3</span>")
        .contains("href=\"" + DOCUMENT_URI + "?_inverse=skos:broader\"")
        .contains(">skos:broader</a>")
        .contains("<span>more than " + InverseRelations.COUNT_CEILING + "</span>");
    // The overview was fetched through the use case with the profile "list" and no inverse
    // variable — the SPARQL-side contract of the bare _inverse overview.
    assertThat(capturedProfile.get().name()).isEqualTo("list");
    Map<String, String> variables = capturedResource.get().variables();
    assertThat(variables.get("collection")).isEqualTo(DOCUMENT_URI + "?_inverse");
    assertThat(variables).doesNotContainKey("inverse");
    // The overview is cached under the same key as a bare ?_inverse request: a second identical
    // GET is served from the cache without another list query.
    mockMvc
        .perform(get(DOC).with(serverName("data.example.org")).accept("text/html"))
        .andExpect(status().isOk());
    assertThat(listCalls.get()).isEqualTo(1);
  }

  @Test
  void htmlPageOfAResourceWithoutIncomingRelationsShowsZeroCounts() throws Exception {
    // A resource without incoming relations yields an empty overview graph, which the repository
    // reports as not found; the page must not fail on that — every declared predicate counts zero.
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/organisatie/43").with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .contains("href=\"" + BASE + "/doc/organisatie/43?_inverse=imjv:stof\"")
        .contains("href=\"" + BASE + "/doc/organisatie/43?_inverse=skos:broader\"")
        .contains("<span>0</span>");
  }

  @Test
  void unknownInversePredicateGivesThe404Problem() throws Exception {
    // Feature 023: _inverse is answered only for predicates the tenant declares inverse-able; any
    // other predicate gets the 404 problem, before any query — like a property that is not large.
    for (String predicate : List.of("co:element", "skos:narrower")) {
      mockMvc
          .perform(
              get(DOC)
                  .with(serverName("data.example.org"))
                  .queryParam("_inverse", predicate)
                  .accept("text/turtle"))
          .andExpect(status().isNotFound())
          .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
          .andExpect(jsonPath("$.type").value(NOT_FOUND_TYPE));
    }
    assertThat(listCalls.get()).isZero();
  }

  @Test
  void inverseListOfAnUnknownResourceGivesThe404Problem() throws Exception {
    mockMvc
        .perform(
            get("/doc/organisatie/999")
                .with(serverName("data.example.org"))
                .queryParam("_inverse", "imjv:stof")
                .accept("text/turtle"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(NOT_FOUND_TYPE));
  }
}
