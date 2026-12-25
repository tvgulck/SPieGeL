package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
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
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.XSD;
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
 * Feature 038 (FR-ES-01 phase 2): an {@code events} endpoint serves the domain's event stream as
 * data — the moves, removals and new versions recorded in the store (FR-URI-11). The tenant's
 * configured event query runs once per boot at the public access level, bounded by {@code
 * max-events} and cached; HTML lists the events with their date, type and a link to the affected
 * resource, an RDF Accept header gets the events as a {@code hydra:Collection}, and an empty stream
 * shows an empty-state message.
 */
@SpringBootTest(
    classes = EventsEndpointIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class EventsEndpointIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String EMPTY_BASE = "https://empty.example.org";
  private static final String PAGED_BASE = "https://paged.example.org";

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

    /** The number of times the event query reached the store, and the bound it was given. */
    static final AtomicInteger QUERY_COUNT = new AtomicInteger();

    static final AtomicInteger LAST_MAX_RESULTS = new AtomicInteger();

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
                      EndpointConfiguration.Kind.EVENTS, "/events", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              new TenantConfiguration.DatasetMetadata(
                  "Example domain", null, null, null, null, null, null, null),
              "store",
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
      TenantConfiguration empty =
          new TenantConfiguration(
              "empty",
              URI.create(EMPTY_BASE),
              "empty.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.EVENTS, "/events", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              null,
              "store",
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
              new TenantConfiguration.EventStream(
                  "SELECT ?s ?date ?type WHERE { ?s ?p ?o } # EMPTY-STREAM", 50),
              null,
              null,
              null,
              null,
              null,
              null);
      // Feature 051: a tenant with a page size of 1, so its two events span two pages and the
      // stream's next/previous links exist.
      TenantConfiguration paged =
          new TenantConfiguration(
              "paged",
              URI.create(PAGED_BASE),
              "paged.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.EVENTS, "/events", null, 0, null)),
              null,
              List.of(),
              List.of(),
              1,
              Map.of(),
              null,
              "paged-store",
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
      return new WebAdapterConfiguration(List.of(example, empty, paged), List.of());
    }

    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      QueryPort port =
          (userContext, query, timeout, maxResults) -> {
            QUERY_COUNT.incrementAndGet();
            LAST_MAX_RESULTS.set(maxResults);
            if (query.contains("EMPTY-STREAM")) {
              return QueryResult.select(List.of());
            }
            SimpleRDF rdf = new SimpleRDF();
            Map<String, RDFTerm> row1 = new LinkedHashMap<>();
            row1.put("s", rdf.createIRI(BASE + "/id/organisatie/1"));
            row1.put("date", rdf.createLiteral("2026-12-20"));
            row1.put("type", rdf.createLiteral("move"));
            Map<String, RDFTerm> row2 = new LinkedHashMap<>();
            row2.put("s", rdf.createIRI(BASE + "/id/organisatie/2"));
            row2.put("date", rdf.createLiteral("2026-12-18"));
            row2.put("type", rdf.createLiteral("removal"));
            return QueryResult.select(List.of(row1, row2));
          };
      // Feature 051: the paged tenant's own store, with two events on its own base URI.
      QueryPort pagedPort =
          (userContext, query, timeout, maxResults) -> {
            SimpleRDF rdf = new SimpleRDF();
            Map<String, RDFTerm> row1 = new LinkedHashMap<>();
            row1.put("s", rdf.createIRI(PAGED_BASE + "/id/organisatie/1"));
            row1.put("date", rdf.createLiteral("2026-12-20"));
            row1.put("type", rdf.createLiteral("move"));
            Map<String, RDFTerm> row2 = new LinkedHashMap<>();
            row2.put("s", rdf.createIRI(PAGED_BASE + "/id/organisatie/2"));
            row2.put("date", rdf.createLiteral("2026-12-18"));
            row2.put("type", rdf.createLiteral("removal"));
            return QueryResult.select(List.of(row1, row2));
          };
      return Map.of(
          "store",
          new DataSourceBinding(port, Duration.ofSeconds(10), 1000),
          "paged-store",
          new DataSourceBinding(pagedPort, Duration.ofSeconds(10), 1000));
    }

    @Bean
    DeploymentInfo deploymentInfo() {
      return new DeploymentInfo("test-boot");
    }

    @Bean
    be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache descriptionCache() {
      return new StubDescriptionCache();
    }

    @Bean
    be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        throw new be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException(
            spResource);
      };
    }
  }

  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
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
  void htmlListsTheEventsWithDateTypeAndLink() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/events").with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .contains("href=\"" + BASE + "/id/organisatie/1\"")
        .contains("move")
        .contains("2026-12-20")
        .contains("href=\"" + BASE + "/id/organisatie/2\"")
        .contains("removal")
        .contains("2026-12-18");
  }

  @Test
  void rdfServesTheEventsAsAGraph() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/events").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .contains("hydra:Collection")
        .contains(BASE + "/id/organisatie/1")
        .contains(BASE + "/id/organisatie/2")
        .contains("move")
        .contains("removal");
  }

  @Test
  void emptyStreamShowsAnEmptyStateMessage() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/events").with(serverName("empty.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("No recent events.").doesNotContain("could not be loaded");
  }

  @Test
  void theQueryIsBoundedByMaxEvents() throws Exception {
    mockMvc.perform(get("/events").with(serverName("data.example.org")));
    // max-events 50 (the default), the data source allows 1000: the bound sent is 50.
    assertThat(TestApp.LAST_MAX_RESULTS.get()).isEqualTo(50);
  }

  @Test
  void theStreamIsCachedPerBoot() throws Exception {
    int before = TestApp.QUERY_COUNT.get();
    mockMvc.perform(get("/events").with(serverName("data.example.org")));
    mockMvc.perform(get("/events").with(serverName("data.example.org")).accept("text/turtle"));
    // Two requests, at most one read of the store: the stream is cached for the boot.
    assertThat(TestApp.QUERY_COUNT.get() - before).isLessThanOrEqualTo(1);
  }

  @Test
  void headCarriesTheGetContentLengthAndAnEmptyBody() throws Exception {
    // FR-CN-09 (feature 047): a HEAD on the events stream answers the Content-Length of the GET —
    // as an RDF graph and as an HTML page — and an empty body.
    assertHeadCarriesTheGetContentLengthAndAnEmptyBody("/events", "text/turtle");
    assertHeadCarriesTheGetContentLengthAndAnEmptyBody("/events", "text/html");
  }

  /**
   * Performs a {@code GET} that must give {@code 200} in the asked RDF format and parses the body
   * into a model.
   */
  private Model getRdf(String path, String host, String accept, Lang lang) throws Exception {
    String body =
        mockMvc
            .perform(get(path).with(serverName(host)).accept(accept))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith(accept))
            .andReturn()
            .getResponse()
            .getContentAsString();
    Model model = ModelFactory.createDefaultModel();
    RDFDataMgr.read(model, new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)), lang);
    return model;
  }

  /** The object of the collection's single {@code <ns>:view} triple: the view or node. */
  private static Resource viewNode(Model model, Resource collection, String ns) {
    List<Statement> views =
        model.listStatements(collection, model.createProperty(ns, "view"), (RDFNode) null).toList();
    assertThat(views).as("the collection carries one %sview triple", ns).hasSize(1);
    return views.get(0).getObject().asResource();
  }

  @Test
  void turtleStreamCarriesTheLdesTreeProfile() throws Exception {
    // Feature 051 (ADR 0078): page 1 of the paged tenant (page size 1, two events) is a
    // hydra:Collection that is also an ldes:EventStream, with tree:member next to hydra:member, a
    // tree:view node that reuses the Hydra page links, and the LDES paths of the query's
    // variables.
    Model model = getRdf("/events", "paged.example.org", "text/turtle", Lang.TURTLE);
    Resource stream = model.createResource(PAGED_BASE + "/events");
    // (a) the additional type, next to the existing hydra:Collection
    assertThat(
            model.contains(
                stream, RDF.type, model.createResource(LdesTreePage.LDES_NS + "EventStream")))
        .isTrue();
    assertThat(
            model.contains(stream, RDF.type, model.createResource(HydraListPage.NS + "Collection")))
        .isTrue();
    // (b) tree:member next to hydra:member, pointing at the same member node
    List<Statement> hydraMembers =
        model
            .listStatements(
                stream, model.createProperty(HydraListPage.NS, "member"), (RDFNode) null)
            .toList();
    List<Statement> treeMembers =
        model
            .listStatements(
                stream, model.createProperty(LdesTreePage.TREE_NS, "member"), (RDFNode) null)
            .toList();
    assertThat(hydraMembers).hasSize(1);
    assertThat(treeMembers).hasSize(1);
    assertThat(treeMembers.get(0).getObject()).isEqualTo(hydraMembers.get(0).getObject());
    Resource member = hydraMembers.get(0).getObject().asResource();
    assertThat(
            model.contains(
                member,
                model.createProperty(EventsEndpointHandler.SPIEGEL_NS, "about"),
                model.createResource(PAGED_BASE + "/id/organisatie/1")))
        .isTrue();
    // (c) the tree:view node reuses the Hydra page links as tree:next/tree:previous
    Resource node = viewNode(model, stream, LdesTreePage.TREE_NS);
    assertThat(model.contains(node, RDF.type, model.createResource(LdesTreePage.TREE_NS + "Node")))
        .isTrue();
    assertThat(
            model.contains(
                node,
                model.createProperty(LdesTreePage.TREE_NS, "next"),
                model.createResource(PAGED_BASE + "/events?_page=2")))
        .isTrue();
    Resource view = viewNode(model, stream, HydraListPage.NS);
    assertThat(
            model.contains(
                view, RDF.type, model.createResource(HydraListPage.NS + "PartialCollectionView")))
        .isTrue();
    assertThat(
            model.contains(
                view,
                model.createProperty(HydraListPage.NS, "first"),
                model.createResource(PAGED_BASE + "/events")))
        .isTrue();
    assertThat(
            model.contains(
                view,
                model.createProperty(HydraListPage.NS, "next"),
                model.createResource(PAGED_BASE + "/events?_page=2")))
        .isTrue();
    // the LDES paths point at the predicates under which the query's variables land on a member
    assertThat(
            model.contains(
                stream,
                model.createProperty(LdesTreePage.LDES_NS, "timestampPath"),
                model.createResource("http://purl.org/dc/terms/date")))
        .isTrue();
    assertThat(
            model.contains(
                stream,
                model.createProperty(LdesTreePage.LDES_NS, "versionOfPath"),
                model.createResource(EventsEndpointHandler.SPIEGEL_NS + "about")))
        .isTrue();
  }

  @Test
  void jsonLdStreamCarriesTheLdesTreeProfile() throws Exception {
    // Feature 051: the same profile in JSON-LD — the LDES type, the tree:member triples, the
    // tree:view node with its next link and the timestampPath.
    Model model = getRdf("/events", "paged.example.org", "application/ld+json", Lang.JSONLD);
    Resource stream = model.createResource(PAGED_BASE + "/events");
    assertThat(
            model.contains(
                stream, RDF.type, model.createResource(LdesTreePage.LDES_NS + "EventStream")))
        .isTrue();
    assertThat(
            model
                .listStatements(
                    stream, model.createProperty(LdesTreePage.TREE_NS, "member"), (RDFNode) null)
                .toList())
        .hasSize(1);
    Resource node = viewNode(model, stream, LdesTreePage.TREE_NS);
    assertThat(model.contains(node, RDF.type, model.createResource(LdesTreePage.TREE_NS + "Node")))
        .isTrue();
    assertThat(
            model.contains(
                node,
                model.createProperty(LdesTreePage.TREE_NS, "next"),
                model.createResource(PAGED_BASE + "/events?_page=2")))
        .isTrue();
    assertThat(
            model.contains(
                stream,
                model.createProperty(LdesTreePage.LDES_NS, "timestampPath"),
                model.createResource("http://purl.org/dc/terms/date")))
        .isTrue();
  }

  @Test
  void theSecondPageLinksBackWithTreePreviousAndHasNoNext() throws Exception {
    // Feature 051: page 2 carries the second event and a tree:view node whose tree:previous reuses
    // the Hydra previous link — the bare stream URI — and that has no next.
    Model model = getRdf("/events?_page=2", "paged.example.org", "text/turtle", Lang.TURTLE);
    Resource page = model.createResource(PAGED_BASE + "/events?_page=2");
    assertThat(
            model.contains(
                page, RDF.type, model.createResource(LdesTreePage.LDES_NS + "EventStream")))
        .isTrue();
    List<Statement> members =
        model
            .listStatements(
                page, model.createProperty(LdesTreePage.TREE_NS, "member"), (RDFNode) null)
            .toList();
    assertThat(members).hasSize(1);
    assertThat(
            model.contains(
                members.get(0).getObject().asResource(),
                model.createProperty(EventsEndpointHandler.SPIEGEL_NS, "about"),
                model.createResource(PAGED_BASE + "/id/organisatie/2")))
        .isTrue();
    Resource node = viewNode(model, page, LdesTreePage.TREE_NS);
    assertThat(
            model.contains(
                node,
                model.createProperty(LdesTreePage.TREE_NS, "previous"),
                model.createResource(PAGED_BASE + "/events")))
        .isTrue();
    assertThat(
            model
                .listStatements(
                    node, model.createProperty(LdesTreePage.TREE_NS, "next"), (RDFNode) null)
                .toList())
        .isEmpty();
    Resource view = viewNode(model, page, HydraListPage.NS);
    assertThat(
            model.contains(
                view,
                model.createProperty(HydraListPage.NS, "previous"),
                model.createResource(PAGED_BASE + "/events")))
        .isTrue();
    assertThat(
            model
                .listStatements(
                    view, model.createProperty(HydraListPage.NS, "next"), (RDFNode) null)
                .toList())
        .isEmpty();
  }

  @Test
  void htmlListsTheWholeStreamAndIgnoresThePageParameter() throws Exception {
    // Feature 051 pages only the RDF stream: the HTML page is unchanged and lists the boot's
    // events whole, with or without _page.
    for (String path : List.of("/events", "/events?_page=2")) {
      MvcResult result =
          mockMvc
              .perform(get(path).with(serverName("paged.example.org")))
              .andExpect(status().isOk())
              .andExpect(content().contentTypeCompatibleWith("text/html"))
              .andReturn();
      String body = result.getResponse().getContentAsString();
      assertThat(body)
          .contains("href=\"" + PAGED_BASE + "/id/organisatie/1\"")
          .contains("href=\"" + PAGED_BASE + "/id/organisatie/2\"")
          .contains("2026-12-20")
          .contains("2026-12-18");
    }
  }

  @Test
  void anEmptyStreamDeclaresTheEventStreamTypeButNoMembersOrPaths() throws Exception {
    // Feature 051: an empty stream is still an ldes:EventStream, but declares no tree:member and
    // no LDES paths — there are no members carrying them.
    Model model = getRdf("/events", "empty.example.org", "text/turtle", Lang.TURTLE);
    Resource stream = model.createResource(EMPTY_BASE + "/events");
    assertThat(
            model.contains(
                stream, RDF.type, model.createResource(LdesTreePage.LDES_NS + "EventStream")))
        .isTrue();
    assertThat(
            model
                .listStatements(
                    stream, model.createProperty(LdesTreePage.TREE_NS, "member"), (RDFNode) null)
                .toList())
        .isEmpty();
    assertThat(
            model
                .listStatements(
                    stream,
                    model.createProperty(LdesTreePage.LDES_NS, "timestampPath"),
                    (RDFNode) null)
                .toList())
        .isEmpty();
    assertThat(
            model
                .listStatements(
                    stream,
                    model.createProperty(LdesTreePage.LDES_NS, "versionOfPath"),
                    (RDFNode) null)
                .toList())
        .isEmpty();
  }

  @Test
  void anInvalidPageParameterGivesThe400Problem() throws Exception {
    // ADR 0015, decision 3, as on a query collection (feature 042): _page must be a positive
    // integer.
    mockMvc
        .perform(
            get("/events?_page=abc").with(serverName("paged.example.org")).accept("text/turtle"))
        .andExpect(status().isBadRequest());
  }

  /** The object of the collection's single {@code <ns>:shape} triple: the member shape. */
  private static Resource shapeNode(Model model, Resource collection, String ns) {
    List<Statement> shapes =
        model
            .listStatements(collection, model.createProperty(ns, "shape"), (RDFNode) null)
            .toList();
    assertThat(shapes).as("the collection carries one %sshape triple", ns).hasSize(1);
    return shapes.get(0).getObject().asResource();
  }

  /** The {@code sh:property} constraint of the shape with the given {@code sh:path}. */
  private static Resource propertyShapeOf(Model model, Resource shape, String path) {
    List<Statement> properties =
        model
            .listStatements(
                shape, model.createProperty(LdesTreePage.SH_NS, "property"), (RDFNode) null)
            .toList();
    List<Resource> matching =
        properties.stream()
            .map(Statement::getObject)
            .map(RDFNode::asResource)
            .filter(
                property ->
                    model.contains(
                        property,
                        model.createProperty(LdesTreePage.SH_NS, "path"),
                        model.createProperty(path)))
            .toList();
    assertThat(matching).as("the shape carries one property constraint for %s", path).hasSize(1);
    return matching.get(0);
  }

  @Test
  void turtleStreamCarriesTheTreeCollectionTypeAndMemberShape() throws Exception {
    // Feature 083 (ADR 0111): next to the feature-051 profile the stream states explicitly that it
    // is a tree:Collection and links — when it has members — with tree:shape and ldes:shape to an
    // inline SHACL shape of its members. All feature-051 triples stay in place.
    Model model = getRdf("/events", "paged.example.org", "text/turtle", Lang.TURTLE);
    Resource stream = model.createResource(PAGED_BASE + "/events");
    // (a) the TREE collection type, next to ldes:EventStream and hydra:Collection
    assertThat(
            model.contains(
                stream, RDF.type, model.createResource(LdesTreePage.TREE_NS + "Collection")))
        .isTrue();
    assertThat(
            model.contains(
                stream, RDF.type, model.createResource(LdesTreePage.LDES_NS + "EventStream")))
        .isTrue();
    assertThat(
            model.contains(stream, RDF.type, model.createResource(HydraListPage.NS + "Collection")))
        .isTrue();
    // (b) tree:shape and ldes:shape point at the same inline shape node
    Resource shape = shapeNode(model, stream, LdesTreePage.TREE_NS);
    assertThat(shapeNode(model, stream, LdesTreePage.LDES_NS)).isEqualTo(shape);
    // (c) the shape describes what every member carries: a spiegel:Event with exactly one
    // spiegel:eventType literal, at most one dct:date literal and exactly one spiegel:about link
    assertThat(
            model.contains(shape, RDF.type, model.createResource(LdesTreePage.SH_NS + "NodeShape")))
        .isTrue();
    assertThat(
            model.contains(
                shape,
                model.createProperty(LdesTreePage.SH_NS, "targetClass"),
                model.createResource(EventsEndpointHandler.SPIEGEL_NS + "Event")))
        .isTrue();
    Resource eventType =
        propertyShapeOf(model, shape, EventsEndpointHandler.SPIEGEL_NS + "eventType");
    assertThat(
            model.contains(
                eventType,
                model.createProperty(LdesTreePage.SH_NS, "minCount"),
                model.createTypedLiteral("1", XSD.integer.getURI())))
        .isTrue();
    assertThat(
            model.contains(
                eventType,
                model.createProperty(LdesTreePage.SH_NS, "maxCount"),
                model.createTypedLiteral("1", XSD.integer.getURI())))
        .isTrue();
    assertThat(
            model.contains(
                eventType,
                model.createProperty(LdesTreePage.SH_NS, "nodeKind"),
                model.createResource(LdesTreePage.SH_NS + "Literal")))
        .isTrue();
    Resource date = propertyShapeOf(model, shape, "http://purl.org/dc/terms/date");
    assertThat(
            model
                .listStatements(
                    date, model.createProperty(LdesTreePage.SH_NS, "minCount"), (RDFNode) null)
                .toList())
        .as("dct:date is optional on a member")
        .isEmpty();
    assertThat(
            model.contains(
                date,
                model.createProperty(LdesTreePage.SH_NS, "maxCount"),
                model.createTypedLiteral("1", XSD.integer.getURI())))
        .isTrue();
    Resource about = propertyShapeOf(model, shape, EventsEndpointHandler.SPIEGEL_NS + "about");
    assertThat(
            model.contains(
                about,
                model.createProperty(LdesTreePage.SH_NS, "minCount"),
                model.createTypedLiteral("1", XSD.integer.getURI())))
        .isTrue();
    assertThat(
            model.contains(
                about,
                model.createProperty(LdesTreePage.SH_NS, "nodeKind"),
                model.createResource(LdesTreePage.SH_NS + "IRI")))
        .isTrue();
    // (d) the pre-existing member and profile triples are untouched
    assertThat(
            model
                .listStatements(
                    stream, model.createProperty(HydraListPage.NS, "member"), (RDFNode) null)
                .toList())
        .hasSize(1);
    assertThat(
            model.contains(
                stream,
                model.createProperty(LdesTreePage.LDES_NS, "timestampPath"),
                model.createResource("http://purl.org/dc/terms/date")))
        .isTrue();
  }

  @Test
  void theCollectionMetadataAppearsInEveryNegotiatedRdfFormat() throws Exception {
    // Feature 083: the tree:Collection type and the tree:shape/ldes:shape link to the member shape
    // appear in all five negotiated RDF formats, not only in Turtle.
    Map<String, Lang> formats = new LinkedHashMap<>();
    formats.put("text/turtle", Lang.TURTLE);
    formats.put("application/ld+json", Lang.JSONLD);
    formats.put("application/n-triples", Lang.NTRIPLES);
    formats.put("application/rdf+xml", Lang.RDFXML);
    formats.put("application/rdf+json", Lang.RDFJSON);
    for (Map.Entry<String, Lang> format : formats.entrySet()) {
      Model model = getRdf("/events", "paged.example.org", format.getKey(), format.getValue());
      Resource stream = model.createResource(PAGED_BASE + "/events");
      assertThat(
              model.contains(
                  stream, RDF.type, model.createResource(LdesTreePage.TREE_NS + "Collection")))
          .as("tree:Collection type in %s", format.getKey())
          .isTrue();
      Resource shape = shapeNode(model, stream, LdesTreePage.TREE_NS);
      assertThat(shapeNode(model, stream, LdesTreePage.LDES_NS))
          .as("ldes:shape points at the same node in %s", format.getKey())
          .isEqualTo(shape);
      assertThat(
              model.contains(
                  shape, RDF.type, model.createResource(LdesTreePage.SH_NS + "NodeShape")))
          .as("the shape is a sh:NodeShape in %s", format.getKey())
          .isTrue();
      assertThat(
              model.contains(
                  shape,
                  model.createProperty(LdesTreePage.SH_NS, "targetClass"),
                  model.createResource(EventsEndpointHandler.SPIEGEL_NS + "Event")))
          .as("the shape targets spiegel:Event in %s", format.getKey())
          .isTrue();
      assertThat(
              model
                  .listStatements(
                      shape, model.createProperty(LdesTreePage.SH_NS, "property"), (RDFNode) null)
                  .toList())
          .as("the shape carries its three property constraints in %s", format.getKey())
          .hasSize(3);
    }
  }

  @Test
  void theSecondPageCarriesTheShapeAndKeepsItsPagingLinks() throws Exception {
    // Feature 083: every page describes itself as a TREE collection with the member shape, and the
    // paging links of feature 051 remain correct — page 2 has a tree:previous to the bare stream
    // URI and no next link.
    Model model = getRdf("/events?_page=2", "paged.example.org", "text/turtle", Lang.TURTLE);
    Resource page = model.createResource(PAGED_BASE + "/events?_page=2");
    assertThat(
            model.contains(
                page, RDF.type, model.createResource(LdesTreePage.TREE_NS + "Collection")))
        .isTrue();
    Resource shape = shapeNode(model, page, LdesTreePage.TREE_NS);
    assertThat(
            model.contains(
                shape,
                model.createProperty(LdesTreePage.SH_NS, "targetClass"),
                model.createResource(EventsEndpointHandler.SPIEGEL_NS + "Event")))
        .isTrue();
    Resource node = viewNode(model, page, LdesTreePage.TREE_NS);
    assertThat(
            model.contains(
                node,
                model.createProperty(LdesTreePage.TREE_NS, "previous"),
                model.createResource(PAGED_BASE + "/events")))
        .isTrue();
    assertThat(
            model
                .listStatements(
                    node, model.createProperty(LdesTreePage.TREE_NS, "next"), (RDFNode) null)
                .toList())
        .isEmpty();
  }

  @Test
  void anEmptyStreamDeclaresTheCollectionTypeButNoShape() throws Exception {
    // Feature 083: an empty stream is still a tree:Collection (like it is an ldes:EventStream),
    // but declares no tree:shape or ldes:shape — there are no members to conform to the shape.
    Model model = getRdf("/events", "empty.example.org", "text/turtle", Lang.TURTLE);
    Resource stream = model.createResource(EMPTY_BASE + "/events");
    assertThat(
            model.contains(
                stream, RDF.type, model.createResource(LdesTreePage.TREE_NS + "Collection")))
        .isTrue();
    assertThat(
            model
                .listStatements(
                    stream, model.createProperty(LdesTreePage.TREE_NS, "shape"), (RDFNode) null)
                .toList())
        .isEmpty();
    assertThat(
            model
                .listStatements(
                    stream, model.createProperty(LdesTreePage.LDES_NS, "shape"), (RDFNode) null)
                .toList())
        .isEmpty();
  }
}
