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
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Integration tests for feature 041 (FR-HTML-05): the {@code _search} keyword parameter on the
 * paged lists of ADR 0015. The tenant declares the large property {@code co:element} and a page
 * size of 2, so a list of three members has two pages. The stub use case answers the profile {@code
 * list} the way the SPARQL side is contracted to — and, since feature 041, filters the members by
 * their label when the resource carries a {@code search} variable: case-insensitive CONTAINS,
 * applied before paging, exactly like the search templates of {@code ListQueries} do on the store.
 * Like the repository, it reports an empty page graph as not found.
 */
@SpringBootTest(
    classes = ListSearchIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class ListSearchIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String DOC = "/doc/organisatie/42";
  private static final String DOCUMENT_URI = BASE + DOC;
  private static final String LIST = DOCUMENT_URI + "?_property=co:element";

  /** The canonical list URI with a keyword: the keyword is percent-encoded in the query string. */
  private static final String LIST_SEARCH = LIST + "&_search=element+b";

  private static final String LIST_SEARCH_ALL = LIST + "&_search=element";
  private static final String HYDRAC = "http://www.w3.org/ns/hydra/core#";
  private static final String HAS_MORE = "https://w3id.org/spiegel/ns/hasMore";
  private static final String NOT_FOUND_TYPE = "https://w3id.org/spiegel/problem/not-found";

  /** The predicate of the description that matches the large property {@code co:element}. */
  private static final String ELEMENT = "https://data.example.org/ns/co#element";

  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String MEMBER_A = BASE + "/id/element/a";
  private static final String MEMBER_B = BASE + "/id/element/b";
  private static final String MEMBER_C = BASE + "/id/element/c";
  private static final String REFERRING = BASE + "/id/emissie/5";

  /** The last {@link SpResource} the stub use case was called with. */
  private static final AtomicReference<SpResource> capturedResource = new AtomicReference<>();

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
     * queries, filtered by the {@code search} variable when present (feature 041): the members
     * whose label contains the keyword, case-insensitively, paged over the filtered set. Like the
     * SPARQL repository, an empty page graph is reported as not found.
     */
    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        capturedResource.set(spResource);
        if (!"42".equals(spResource.localid())) {
          throw new ResourceNotFoundException(spResource);
        }
        SimpleRDF rdf = new SimpleRDF();
        if ("list".equals(profile.name())) {
          Graph graph = listGraph(rdf, spResource.variables());
          if (graph.size() == 0) {
            // The repository answers an empty graph as Optional.empty(), which the use case
            // turns into a 404 — an out-of-range page and a search without matches alike.
            throw new ResourceNotFoundException(spResource);
          }
          return graph;
        }
        String resourceUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        Graph graph = rdf.createGraph();
        IRI resource = rdf.createIRI(resourceUri);
        graph.add(resource, rdf.createIRI(ELEMENT), rdf.createIRI(MEMBER_A));
        graph.add(
            rdf.createIRI(MEMBER_A), rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Element A"));
        graph.add(resource, rdf.createIRI("http://example.org/p"), rdf.createLiteral("value"));
        return graph;
      };
    }

    /** The label of a member, as the list queries choose it for this stub's data. */
    private static String labelOf(String memberUri) {
      return "Element " + memberUri.substring(memberUri.lastIndexOf('/') + 1);
    }

    /**
     * The raw page graph of a list: the members of the page as {@code hydra:member} triples under
     * an arbitrary subject (the handler re-roots them at the collection URI), each with its label,
     * and the {@code hasMore} marker when the "store" fetched N+1 rows. A {@code search} variable
     * filters the members by their label before paging, like the search templates do on the store.
     */
    private static Graph listGraph(SimpleRDF rdf, Map<String, String> variables) {
      Graph graph = rdf.createGraph();
      IRI page = rdf.createIRI("https://store.example.org/page");
      IRI member = rdf.createIRI(HYDRAC + "member");
      String search = variables.get("search");
      if (variables.containsKey("property")) {
        List<String> all = new ArrayList<>(List.of(MEMBER_A, MEMBER_B, MEMBER_C));
        if (search != null) {
          String keyword = search.toLowerCase(Locale.ROOT);
          all.removeIf(uri -> !labelOf(uri).toLowerCase(Locale.ROOT).contains(keyword));
        }
        int pageNumber = Integer.parseInt(variables.get("page"));
        int size = Integer.parseInt(variables.get("pageSize"));
        int from = (pageNumber - 1) * size;
        int fetched = Math.min(size + 1, all.size() - from); // the store fetches N+1 rows
        for (int i = from; i < from + Math.min(fetched, size); i++) {
          graph.add(page, member, rdf.createIRI(all.get(i)));
          graph.add(
              rdf.createIRI(all.get(i)),
              rdf.createIRI(RDFS_LABEL),
              rdf.createLiteral(labelOf(all.get(i))));
        }
        if (fetched > size) {
          graph.add(page, rdf.createIRI(HAS_MORE), rdf.createLiteral("true"));
        }
      } else if (variables.containsKey("inverse")) {
        // _inverse=<predicate>: the resources that refer through it, filtered by label when a
        // keyword is present.
        if (search == null
            || "Emissie 5".toLowerCase(Locale.ROOT).contains(search.toLowerCase(Locale.ROOT))) {
          graph.add(page, member, rdf.createIRI(REFERRING));
          graph.add(
              rdf.createIRI(REFERRING), rdf.createIRI(RDFS_LABEL), rdf.createLiteral("Emissie 5"));
        }
      } else {
        // Bare _inverse: the overview of incoming predicates; it ignores the keyword.
        IRI predicate = rdf.createIRI("http://example.org/stof");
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
  void searchFiltersTheMembersByLabelCaseInsensitively() throws Exception {
    // Feature 041 (FR-HTML-05): ?_property=co:element&_search=element+b keeps only the members
    // whose label contains the keyword; the keyword travels as the variable "search" of the
    // resource (the SPARQL-side contract) and the canonical list URI carries it percent-encoded.
    Model model = getTurtle(mockMvc, DOC, "_property", "co:element", "_search", "element b");
    Resource collection = model.createResource(LIST_SEARCH);
    assertThat(model.contains(collection, RDF.type, model.createResource(HYDRAC + "Collection")))
        .isTrue();
    assertThat(membersOf(model, collection)).containsExactly(MEMBER_B);
    Map<String, String> variables = capturedResource.get().variables();
    assertThat(variables.get("search")).isEqualTo("element b");
    assertThat(variables.get("property")).isEqualTo(ELEMENT);
    assertThat(variables.get("collection")).isEqualTo(LIST_SEARCH);

    // Case-insensitive: an uppercase keyword matches the same member.
    Model upper = getTurtle(mockMvc, DOC, "_property", "co:element", "_search", "ELEMENT B");
    assertThat(membersOf(upper, upper.createResource(LIST + "&_search=ELEMENT+B")))
        .containsExactly(MEMBER_B);
  }

  @Test
  void searchIsPreservedInThePaginationLinks() throws Exception {
    // Feature 041: the canonical list URI carries the percent-encoded keyword, so the
    // hydra:first, hydra:previous and hydra:next links of the PartialCollectionView keep the
    // search.
    Model firstPage = getTurtle(mockMvc, DOC, "_property", "co:element", "_search", "element");
    Resource collection = firstPage.createResource(LIST_SEARCH_ALL);
    assertThat(membersOf(firstPage, collection)).containsExactlyInAnyOrder(MEMBER_A, MEMBER_B);
    Resource view = viewOf(firstPage);
    assertThat(objectUri(firstPage, view, "first")).isEqualTo(LIST_SEARCH_ALL);
    assertThat(objectUri(firstPage, view, "next")).isEqualTo(LIST_SEARCH_ALL + "&_page=2");

    Model secondPage =
        getTurtle(mockMvc, DOC, "_property", "co:element", "_search", "element", "_page", "2");
    Resource page2 = secondPage.createResource(LIST_SEARCH_ALL + "&_page=2");
    assertThat(membersOf(secondPage, page2)).containsExactly(MEMBER_C);
    Resource view2 = viewOf(secondPage);
    assertThat(objectUri(secondPage, view2, "first")).isEqualTo(LIST_SEARCH_ALL);
    assertThat(objectUri(secondPage, view2, "previous")).isEqualTo(LIST_SEARCH_ALL);
    assertThat(
            secondPage
                .listStatements(view2, secondPage.createProperty(HYDRAC, "next"), (RDFNode) null)
                .hasNext())
        .isFalse();
  }

  @Test
  void searchFiltersAnInverseListToo() throws Exception {
    // Feature 041: the _inverse=<predicate> lists filter by label as well.
    Model matching = getTurtle(mockMvc, DOC, "_inverse", "imjv:stof", "_search", "emissie");
    Resource collection =
        matching.createResource(DOCUMENT_URI + "?_inverse=imjv:stof&_search=emissie");
    assertThat(membersOf(matching, collection)).containsExactly(REFERRING);
    assertThat(capturedResource.get().variables().get("search")).isEqualTo("emissie");
  }

  @Test
  void aSearchWithoutMatchesIsNotFoundLikeAnOutOfRangePage() throws Exception {
    // A keyword that matches no member leaves an empty page graph, which the repository reports
    // as not found — the same answer as an out-of-range page (the existing list contract).
    mockMvc
        .perform(
            get(DOC)
                .with(serverName("data.example.org"))
                .queryParam("_property", "co:element")
                .queryParam("_search", "benzeen")
                .accept("text/turtle"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(NOT_FOUND_TYPE));
  }

  @Test
  void htmlListPageRendersTheSearchFormAndTheFilteredResults() throws Exception {
    // Feature 041: the HTML list page carries a small search form (method GET, input name
    // _search) that preserves the list's own parameters as hidden fields, shows the current
    // keyword, and lists only the filtered members.
    String body =
        mockMvc
            .perform(
                get(DOC)
                    .with(serverName("data.example.org"))
                    .queryParam("_property", "co:element")
                    .queryParam("_search", "element b")
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn()
            .getResponse()
            .getContentAsString();

    // The form: method GET on the document URI, the list parameter as a hidden field, the
    // keyword in the input.
    assertThat(body).contains("<form");
    assertThat(body).contains("method=\"get\"");
    assertThat(body).contains("action=\"" + DOCUMENT_URI + "\"");
    assertThat(body).contains("name=\"_property\"");
    assertThat(body).contains("value=\"co:element\"");
    assertThat(body).contains("name=\"_search\"");
    assertThat(body).contains("value=\"element b\"");

    // The filtered results: only the matching member, not the others.
    assertThat(body).contains(MEMBER_B);
    assertThat(body).contains("Element b");
    assertThat(body).doesNotContain(MEMBER_A);
    assertThat(body).doesNotContain("Element a");
    assertThat(body).doesNotContain(MEMBER_C);
    assertThat(body).doesNotContain("Element c");
  }

  @Test
  void htmlListPageKeepsTheSearchInItsPaginationLinks() throws Exception {
    // Feature 041: the JSON-LD embedded in the HTML page carries the hydra:next link with the
    // keyword, so a visitor paging through the list keeps the search.
    String body =
        mockMvc
            .perform(
                get(DOC)
                    .with(serverName("data.example.org"))
                    .queryParam("_property", "co:element")
                    .queryParam("_search", "element")
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(body).contains("_search=element&_page=2");
  }

  @Test
  void searchWithoutAListParameterIsAPlainDescriptionRequest() throws Exception {
    // Feature 041: _search only applies to list requests; on a plain description it is ignored
    // and no search form is rendered.
    String body =
        mockMvc
            .perform(
                get(DOC)
                    .with(serverName("data.example.org"))
                    .queryParam("_search", "element")
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(body).doesNotContain("name=\"_search\"");
    assertThat(capturedResource.get().variables()).doesNotContainKey("search");
  }
}
