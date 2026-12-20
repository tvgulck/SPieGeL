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
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import com.apicatalog.jsonld.JsonLdOptions;
import com.apicatalog.jsonld.document.JsonDocument;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.apache.commons.rdf.api.BlankNode;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.riot.RDFParser;
import org.apache.jena.riot.system.jsonld.TitaniumJsonLdOptions;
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
 * Integration tests for feature 003 part 1: framed JSON-LD with the tenant's context and plain
 * {@code application/json} on the {@code document} endpoints (FR-CN-11, ADR 0017 amended
 * 2026-12-17), and the {@code static} endpoint kind that serves the tenant's context files (ADR
 * 0017 decision 4, ADR 0031). The tenant configures the context path {@code /context/v1.jsonld},
 * served by a {@code static} endpoint from {@code contexts/} on the classpath. The stub use case
 * describes local id {@code 42} with a graph that has a literal, a blank node, a linked resource
 * and an incoming relation, so the frame has something to nest and to order.
 */
@SpringBootTest(
    classes = FramedJsonLdIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class FramedJsonLdIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String CONTEXT_PATH = "/context/v1.jsonld";
  private static final String CONTEXT_URI = BASE + CONTEXT_PATH;
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String RESOURCE = BASE + "/id/organisatie/42";
  private static final String NOT_FOUND_TYPE = "https://w3id.org/spiegel/problem/not-found";

  private static final String P = "http://example.org/p";
  private static final String Q = "http://example.org/q";
  private static final String BLANK = "http://example.org/blank";
  private static final String LINK = "http://example.org/link";
  private static final String LABEL = "http://example.org/label";
  private static final String STOF = "http://example.org/stof";
  private static final String REF = "http://example.org/ref";
  private static final String LINKED = "https://other.example/linked";
  private static final String EMISSIE = BASE + "/id/emissie/5";

  @Autowired private MockMvc mockMvc;

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    TenantResolver.class,
    TenantFilter.class,
    EndpointRouteRegistrar.class,
    MetricsRecorder.class,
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
                      "{base}/id/{concept}/{id}"),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.STATIC, "/context/{*file}", "contexts/", 0, null)),
              CONTEXT_PATH);
      return new WebAdapterConfiguration(List.of(example), List.of());
    }

    @Bean
    DeploymentInfo deploymentInfo() {
      return new DeploymentInfo("test-boot");
    }

    @Bean
    DescriptionCache descriptionCache() {
      return new StubDescriptionCache();
    }

    /**
     * Stub that describes local id {@code 42} with a literal, a blank node, a linked resource with
     * its own label and an incoming relation from another resource; anything else is unknown.
     */
    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        if (!"42".equals(spResource.localid())) {
          throw new ResourceNotFoundException(spResource);
        }
        String resourceUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        IRI resource = rdf.createIRI(resourceUri);
        graph.add(resource, rdf.createIRI(P), rdf.createLiteral("value"));
        BlankNode blank = rdf.createBlankNode();
        graph.add(resource, rdf.createIRI(BLANK), blank);
        graph.add(blank, rdf.createIRI(Q), rdf.createLiteral("nested"));
        graph.add(resource, rdf.createIRI(LINK), rdf.createIRI(LINKED));
        graph.add(rdf.createIRI(LINKED), rdf.createIRI(LABEL), rdf.createLiteral("Linked"));
        graph.add(rdf.createIRI(EMISSIE), rdf.createIRI(STOF), resource);
        graph.add(rdf.createIRI(EMISSIE), rdf.createIRI(REF), rdf.createIRI(LINKED));
        return graph;
      };
    }
  }

  /** Sets the server name of the request, as the servlet container would from the Host header. */
  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
  }

  /** Performs a {@code GET} that must give {@code 200} and returns the response body. */
  private String getBody(String path, String accept) throws Exception {
    return mockMvc
        .perform(get(path).with(serverName("data.example.org")).accept(accept))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString();
  }

  /** Parses a response body as JSON. */
  private static JsonObject parseJson(String body) {
    return Json.createReader(new StringReader(body)).readObject();
  }

  /**
   * Reads a framed JSON-LD body with Jena's JSON-LD reader, resolving the context URI through the
   * {@code static} endpoint that serves it, so the expansion sees the real context.
   */
  private Model readFramedJsonLd(String body) throws Exception {
    String contextBody =
        mockMvc
            .perform(get(CONTEXT_PATH).with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonLdOptions options = new JsonLdOptions();
    options.setDocumentLoader(
        (url, loaderOptions) -> JsonDocument.of(new StringReader(contextBody)));
    Model model = ModelFactory.createDefaultModel();
    RDFParser.create()
        .source(new StringReader(body))
        .lang(Lang.JSONLD)
        .set(TitaniumJsonLdOptions.JSONLD_OPTIONS, options)
        .parse(model);
    return model;
  }

  @Test
  void servesFramedJsonLdWithTheTenantsContextAndTheResourceAsTheFirstGraphObject()
      throws Exception {
    // ADR 0017, amended 2026-12-17: one @context with the tenant's context URI, and an array @graph
    // whose first object is the described resource; the .jsonld suffix still gives ld+json.
    MvcResult result =
        mockMvc
            .perform(get(DOCUMENT + ".jsonld").with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/ld+json"))
            .andReturn();
    JsonObject document = parseJson(result.getResponse().getContentAsString());
    assertThat(document.getString("@context")).isEqualTo(CONTEXT_URI);
    JsonArray graph = document.getJsonArray("@graph");
    assertThat(graph).isNotNull();
    assertThat(graph.getJsonObject(0).getString("@id")).isEqualTo(RESOURCE);
    // The incoming relation is the other subject and follows as its own object.
    assertThat(graph).hasSize(2);
    assertThat(graph.getJsonObject(1).getString("@id")).isEqualTo(EMISSIE);

    JsonObject resource = graph.getJsonObject(0);
    // The literal, expanded under the context.
    assertThat(resource.getJsonArray(P).getJsonObject(0).getString("@value")).isEqualTo("value");
    // The blank node is nested in place.
    assertThat(
            resource
                .getJsonArray(BLANK)
                .getJsonObject(0)
                .getJsonArray(Q)
                .getJsonObject(0)
                .getString("@value"))
        .isEqualTo("nested");
    // The linked resource is an object with what the description holds about it.
    assertThat(
            resource
                .getJsonArray(LINK)
                .getJsonObject(0)
                .getJsonArray(LABEL)
                .getJsonObject(0)
                .getString("@value"))
        .isEqualTo("Linked");
    // Where the other subject refers to the resource, it holds only the id, so the resource is not
    // repeated.
    assertThat(graph.getJsonObject(1).getJsonArray(STOF).getJsonObject(0).containsKey("@value"))
        .isFalse();
    assertThat(graph.getJsonObject(1).getJsonArray(STOF).getJsonObject(0).getString("@id"))
        .isEqualTo(RESOURCE);
  }

  @Test
  void framedJsonLdExpandsToTheSameGraphAsTurtle() throws Exception {
    // The framed document is valid JSON-LD: read back with Jena's JSON-LD reader, it gives the same
    // graph as the Turtle representation of the same description.
    String turtle = getBody(DOCUMENT, "text/turtle");
    String jsonLd = getBody(DOCUMENT, "application/ld+json");
    Model turtleModel = ModelFactory.createDefaultModel();
    RDFDataMgr.read(
        turtleModel,
        new ByteArrayInputStream(turtle.getBytes(StandardCharsets.UTF_8)),
        Lang.TURTLE);
    Model jsonLdModel = readFramedJsonLd(jsonLd);
    assertThat(jsonLdModel.size()).isEqualTo(turtleModel.size());
    assertThat(jsonLdModel.isIsomorphicWith(turtleModel)).isTrue();
  }

  @Test
  void plainJsonServesTheSameFramedDocumentWithTheContextInALinkHeader() throws Exception {
    // ADR 0017 decision 6, FR-CN-11: Accept: application/json gives 200 (not 406 as in feature 001)
    // with the same framed document as application/ld+json, and a Link header pointing at the
    // context, as JSON-LD 1.1 allows for plain JSON.
    MvcResult json =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .header(HttpHeaders.ACCEPT, "application/json"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/json"))
            .andReturn();
    MvcResult jsonLd =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .header(HttpHeaders.ACCEPT, "application/ld+json"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/ld+json"))
            .andReturn();
    assertThat(json.getResponse().getContentAsString())
        .isEqualTo(jsonLd.getResponse().getContentAsString());
    List<String> links = json.getResponse().getHeaders(HttpHeaders.LINK);
    // The six format alternates (five RDF formats plus HTML, feature 005), plus the context link
    // for the plain JSON variant.
    assertThat(links).hasSize(7);
    assertThat(links)
        .contains("<" + CONTEXT_URI + ">; rel=\"http://www.w3.org/ns/json-ld#context\"");
  }

  @Test
  void staticEndpointServesTheContextFileAsJsonLdWithLongLivedCaching() throws Exception {
    // ADR 0017 decisions 3 and 4: the context is served from the tenant's own host, as
    // application/ld+json by its .jsonld extension, with a long-lived cache header because contexts
    // are versioned and immutable. The format suffix is not taken off a static endpoint's path.
    String expected =
        new String(
            getClass().getResourceAsStream("/contexts/v1.jsonld").readAllBytes(),
            StandardCharsets.UTF_8);
    mockMvc
        .perform(get(CONTEXT_PATH).with(serverName("data.example.org")))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("application/ld+json"))
        .andExpect(
            header().string(HttpHeaders.CACHE_CONTROL, "public, max-age=31536000, immutable"))
        .andExpect(content().string(expected));
  }

  @Test
  void missingStaticFileGivesA404Problem() throws Exception {
    // A static endpoint answers a file that does not exist with a 404 problem+json.
    mockMvc
        .perform(get("/context/v9.jsonld").with(serverName("data.example.org")))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(NOT_FOUND_TYPE));
  }

  @Test
  void staticPathThatTriesToEscapeTheDirectoryIsRejected() throws Exception {
    // With the security filter chain on the classpath, the StrictHttpFirewall rejects the
    // non-normalised path with 400 before it reaches the app; the handler-level check is covered by
    // StaticEndpointHandlerTest.
    mockMvc
        .perform(get("/context/..%2F..%2Fsecret.jsonld").with(serverName("data.example.org")))
        .andExpect(status().isBadRequest());
  }
}
