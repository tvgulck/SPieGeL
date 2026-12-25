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
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ProblemDetailAdvice;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ResourceNotFoundHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.exception.MovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.RemovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import jakarta.json.Json;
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
 * Integration tests for feature 022 (FR-HTML-05, the collections part): the {@code collection}
 * endpoint serves a SKOS collection with its members. Configured like a {@code document} endpoint,
 * it resolves the collection's resource URI from the path variables and fetches the description
 * graph through the use case; in RDF the answer is that graph plus the {@code skos:member} members
 * as a {@code hydra:Collection} at the request URI, as HTML a page with the collection's label and
 * its members as links. A recorded move answers {@code 301}, a recorded removal {@code 410}, an
 * unknown collection the {@code 404} problem, and the graph is cached and revalidated with an
 * entity tag like a document (ADR 0020).
 */
@SpringBootTest(
    classes = CollectionEndpointIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class CollectionEndpointIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String PATH = "/collection/skos/42";

  /** The request URI, where the hydra:Collection is rooted. */
  private static final String COLLECTION_URI = BASE + PATH;

  /** The collection's resource URI, filled into the endpoint's resource template. */
  private static final String RESOURCE = BASE + "/id/skos/42";

  private static final String MEMBER_A = BASE + "/id/skos/a";
  private static final String MEMBER_B = BASE + "/id/skos/b";
  private static final String HYDRA = "http://www.w3.org/ns/hydra/core#";
  private static final String SKOS = "http://www.w3.org/2004/02/skos/core#";
  private static final String FOAF = "http://xmlns.com/foaf/0.1/";
  private static final String HYDRA_CONTEXT = BASE + "/context/hydra.jsonld";
  private static final String NOT_FOUND_TYPE = "https://w3id.org/spiegel/problem/not-found";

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
     * Stub that describes the collection {@code 42} with two {@code skos:member} members, throws a
     * recorded move for {@code moved}, a recorded removal for {@code removed}, and knows no other
     * local id.
     */
    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        capturedResource.set(spResource);
        capturedProfile.set(profile);
        calls.incrementAndGet();
        switch (spResource.localid()) {
          case "moved" -> throw new MovedException(BASE + "/id/skos/new");
          case "removed" -> throw new RemovedException("2026-12-18");
          case "42" -> {
            return collectionGraph();
          }
          default -> throw new ResourceNotFoundException(spResource);
        }
      };
    }

    /** The description graph of the collection: its type, labels and two members with labels. */
    private static Graph collectionGraph() {
      SimpleRDF rdf = new SimpleRDF();
      Graph graph = rdf.createGraph();
      IRI collection = rdf.createIRI(RESOURCE);
      graph.add(
          collection,
          rdf.createIRI("http://www.w3.org/1999/02/22-rdf-syntax-ns#type"),
          rdf.createIRI(SKOS + "Collection"));
      graph.add(
          collection, rdf.createIRI(SKOS + "prefLabel"), rdf.createLiteral("Testcollectie", "nl"));
      graph.add(
          collection,
          rdf.createIRI(SKOS + "prefLabel"),
          rdf.createLiteral("Test collection", "en"));
      graph.add(collection, rdf.createIRI(SKOS + "member"), rdf.createIRI(MEMBER_A));
      graph.add(collection, rdf.createIRI(SKOS + "member"), rdf.createIRI(MEMBER_B));
      graph.add(
          rdf.createIRI(MEMBER_A),
          rdf.createIRI(SKOS + "prefLabel"),
          rdf.createLiteral("Lid A", "nl"));
      graph.add(
          rdf.createIRI(MEMBER_A),
          rdf.createIRI(SKOS + "prefLabel"),
          rdf.createLiteral("Member A", "en"));
      graph.add(
          rdf.createIRI(MEMBER_B),
          rdf.createIRI(SKOS + "prefLabel"),
          rdf.createLiteral("Lid B", "nl"));
      graph.add(
          rdf.createIRI(MEMBER_B),
          rdf.createIRI(SKOS + "prefLabel"),
          rdf.createLiteral("Member B", "en"));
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

  @Test
  void returnsTheDescriptionPlusTheMembersAsAHydraCollectionAtTheRequestUri() throws Exception {
    // FR-HTML-05 (feature 022): the RDF answer is the description graph plus the skos:member
    // members as a hydra:Collection at the request URI; the description keeps its skos:member
    // triples, and the request URI is linked to the collection like a document (FR-URI-07).
    Model model = getTurtle(PATH);
    Resource page = model.createResource(COLLECTION_URI);
    Resource collection = model.createResource(RESOURCE);
    assertThat(model.contains(page, RDF.type, model.createResource(HYDRA + "Collection"))).isTrue();
    assertThat(
            model
                .listStatements(page, model.createProperty(HYDRA, "member"), (RDFNode) null)
                .mapWith(statement -> statement.getObject().asResource().getURI())
                .toList())
        .containsExactly(MEMBER_A, MEMBER_B);
    // The description graph itself is served unchanged, skos:member triples included.
    assertThat(
            model.contains(
                collection, model.createProperty(SKOS + "member"), model.createResource(MEMBER_A)))
        .isTrue();
    assertThat(
            model.contains(
                collection, model.createProperty(SKOS + "member"), model.createResource(MEMBER_B)))
        .isTrue();
    assertThat(model.contains(collection, model.createProperty(SKOS + "prefLabel"), (RDFNode) null))
        .isTrue();
    // FR-URI-07: foaf:primaryTopic and foaf:page between the request URI and the collection.
    assertThat(model.contains(page, model.createProperty(FOAF + "primaryTopic"), collection))
        .isTrue();
    assertThat(model.contains(collection, model.createProperty(FOAF + "page"), page)).isTrue();
    // The use case was called like on a document endpoint, with the resource type "collection".
    SpResource spResource = capturedResource.get();
    assertThat(spResource.namespace()).isEqualTo(BASE);
    assertThat(spResource.pad()).isEqualTo("/id/skos");
    assertThat(spResource.localid()).isEqualTo("42");
    assertThat(spResource.resourceType()).isEqualTo("collection");
    assertThat(spResource.configid()).isEqualTo("example:/collection/{concept}/{id}");
    assertThat(spResource.variables())
        .containsEntry("concept", "skos")
        .containsEntry("id", "42")
        .containsEntry("describes", "resource");
    assertThat(capturedProfile.get().name()).isEqualTo("default");
  }

  @Test
  void aFormatSuffixServesTheSameGraphWithoutVary() throws Exception {
    // FR-CN-02: the format-specific URL .ttl serves the same graph; a format-specific URL carries
    // no Vary: Accept (AC-3.8).
    MvcResult result =
        mockMvc
            .perform(get(PATH + ".ttl").with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    assertThat(result.getResponse().getHeader(HttpHeaders.VARY)).isNull();
    assertThat(result.getResponse().getContentAsString())
        .contains("<" + COLLECTION_URI + ">")
        .contains("<" + MEMBER_A + ">");
  }

  @Test
  void framedJsonLdUsesTheFixedHydraContext() throws Exception {
    // ADR 0015, decision 10: the graph holds a hydra:Collection, so the @context is the fixed
    // Hydra context and the collection at the request URI is the first object of the @graph.
    MvcResult result =
        mockMvc
            .perform(get(PATH).with(serverName("data.example.org")).accept("application/ld+json"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/ld+json"))
            .andReturn();
    JsonObject document =
        Json.createReader(new StringReader(result.getResponse().getContentAsString())).readObject();
    assertThat(document.getString("@context")).isEqualTo(HYDRA_CONTEXT);
    assertThat(document.getJsonArray("@graph").getJsonObject(0).getString("@id"))
        .isEqualTo(COLLECTION_URI);
    assertThat(document.getJsonArray("@graph").getJsonObject(0).getJsonArray(HYDRA + "member"))
        .hasSize(2);
  }

  @Test
  void rendersTheCollectionPageAsHtmlWithItsMembersAsLinks() throws Exception {
    // FR-HTML-05: as HTML the answer is a page with the collection's label and its members as
    // links; the page language is negotiated like any HTML page (feature 012).
    MvcResult result =
        mockMvc
            .perform(get(PATH).with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string(HttpHeaders.CONTENT_LANGUAGE, "nl"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // The title is the collection's label by the tenant's language priority (FR-HTML-10).
    assertThat(body).contains("<h1>Testcollectie</h1>").contains("lang=\"nl\"");
    // Every member is a link to its IRI, shown by its label.
    assertThat(body)
        .contains("<a href=\"" + MEMBER_A + "\">Lid A</a>")
        .contains("<a href=\"" + MEMBER_B + "\">Lid B</a>");
    // FR-HTML-16: the page names its canonical URL.
    assertThat(body).contains("rel=\"canonical\" href=\"" + COLLECTION_URI + "\"");
  }

  @Test
  void negotiatesThePageLanguageFromTheHeader() throws Exception {
    // FR-HTML-12: Accept-Language chooses the page language; a header-negotiated page carries
    // Vary: Accept-Language. The labels follow the tenant's language priority, as on a document
    // page.
    MvcResult result =
        mockMvc
            .perform(
                get(PATH)
                    .with(serverName("data.example.org"))
                    .accept("text/html")
                    .header(HttpHeaders.ACCEPT_LANGUAGE, "en-GB,en;q=0.9,nl;q=0.1"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CONTENT_LANGUAGE, "en"))
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("lang=\"en\"");
    assertThat(result.getResponse().getHeaderValues(HttpHeaders.VARY).toString())
        .contains("Accept-Language");
  }

  @Test
  void unknownCollectionGivesThe404Problem() throws Exception {
    // AC-2.6: the use case throws ResourceNotFoundException, answered as a 404 problem.
    mockMvc
        .perform(
            get("/collection/skos/999").with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(NOT_FOUND_TYPE));
  }

  @Test
  void aMovedCollectionAnswers301ToTheNewCollectionUrl() throws Exception {
    // FR-URI-08: a recorded move answers 301 to the new resource URI mapped back through this
    // endpoint's templates, like on a document endpoint.
    mockMvc
        .perform(
            get("/collection/skos/moved")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isMovedPermanently())
        .andExpect(header().string(HttpHeaders.LOCATION, BASE + "/collection/skos/new"));
  }

  @Test
  void aRemovedCollectionAnswers410WithATombstone() throws Exception {
    // FR-URI-10: a recorded removal answers 410 with the removal triple, to a public caller.
    MvcResult result =
        mockMvc
            .perform(
                get("/collection/skos/removed")
                    .with(serverName("data.example.org"))
                    .accept("text/turtle"))
            .andExpect(status().isGone())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    assertThat(result.getResponse().getContentAsString())
        .contains(RemovedException.REMOVED_PREDICATE)
        .contains("2026-12-18");
  }

  @Test
  void cachesTheGraphAndRevalidatesWithTheETag() throws Exception {
    // ADR 0020: the second identical GET is served from the cache, every 200 carries the weak ETag
    // and Cache-Control, and a matching If-None-Match is answered with 304 without a query.
    getTurtle(PATH);
    getTurtle(PATH);
    assertThat(calls.get()).isEqualTo(1);

    MvcResult first =
        mockMvc
            .perform(get(PATH).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(
                header().string(HttpHeaders.CACHE_CONTROL, "public, max-age=0, must-revalidate"))
            .andReturn();
    String etag = first.getResponse().getHeader(HttpHeaders.ETAG);
    assertThat(etag).matches("W/\"[0-9a-f]{16}\"");
    assertThat(calls.get()).isEqualTo(1);

    MvcResult notModified =
        mockMvc
            .perform(
                get(PATH)
                    .with(serverName("data.example.org"))
                    .accept("text/turtle")
                    .header(HttpHeaders.IF_NONE_MATCH, etag))
            .andExpect(status().isNotModified())
            .andExpect(header().string(HttpHeaders.ETAG, etag))
            .andReturn();
    assertThat(notModified.getResponse().getContentAsString()).isEmpty();
    assertThat(calls.get()).isEqualTo(1);
  }
}
