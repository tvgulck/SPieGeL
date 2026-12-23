package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.apache.commons.rdf.api.BlankNode;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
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
 * Feature 040 (FR-URI-04): blank nodes in the published RDF and HTML are skolemized to stable IRIs
 * of the form {@code {base}/.well-known/genid/{id}} — the id the first 16 hex chars of the SHA-256
 * of the blank node's triples within the result — and the {@code genid} document endpoint makes
 * those IRIs dereferenceable: 200 for an id the store holds, 404 for an unknown one.
 */
@SpringBootTest(
    classes = GenidSkolemIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class GenidSkolemIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String GENID_PATH = "/.well-known/genid/{id}";

  /**
   * The Skolem id of the blank node the stub store serves on the document endpoint: the first 16
   * hex chars of the SHA-256 of its canonical triples, pinned in {@code SkolemizerTest}.
   */
  private static final String KNOWN_ID = "909533b6ce619d21";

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
                      EndpointConfiguration.Kind.DOCUMENT, "/doc/{id}", null, 0, "{base}/id/{id}"),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      GENID_PATH,
                      null,
                      0,
                      "{base}/.well-known/genid/{id}")),
              null);
      return new WebAdapterConfiguration(List.of(example), List.of());
    }

    @Bean
    DeploymentInfo deploymentInfo() {
      return new DeploymentInfo("test-boot");
    }

    @Bean
    DescriptionCache descriptionCache() {
      // No cache: every request runs the query again, so two identical queries answer with fresh
      // blank node labels, like the store does.
      return new DescriptionCache() {
        @Override
        public Optional<Graph> get(CacheKey key) {
          return Optional.empty();
        }

        @Override
        public void put(CacheKey key, Graph description) {}
      };
    }

    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        SimpleRDF rdf = new SimpleRDF();
        if (spResource.configid().endsWith(GENID_PATH)) {
          // The store holds the Skolem IRIs the loading chain published: one known id answers,
          // any other id is not found.
          if (KNOWN_ID.equals(spResource.localid())) {
            Graph graph = rdf.createGraph();
            graph.add(
                rdf.createIRI(BASE + "/.well-known/genid/" + KNOWN_ID),
                rdf.createIRI(BASE + "/ns/q"),
                rdf.createLiteral("value"));
            return graph;
          }
          throw new ResourceNotFoundException(spResource);
        }
        // The document: a blank node with a fresh label on every call, like a store that answers
        // two identical queries with fresh blank node labels.
        Graph graph = rdf.createGraph();
        BlankNode blank = rdf.createBlankNode();
        graph.add(rdf.createIRI(BASE + "/id/x"), rdf.createIRI(BASE + "/ns/p"), blank);
        graph.add(blank, rdf.createIRI(BASE + "/ns/q"), rdf.createLiteral("value"));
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

  /** Parses a Turtle response body back into a model. */
  private static Model parse(String body) {
    Model model = ModelFactory.createDefaultModel();
    RDFDataMgr.read(
        model, new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)), Lang.TURTLE);
    return model;
  }

  /** The distinct Skolem IRIs of a model, sorted. */
  private static List<String> genidIrisOf(Model model) {
    return model.listStatements().toList().stream()
        .flatMap(
            statement -> java.util.stream.Stream.of(statement.getSubject(), statement.getObject()))
        .filter(RDFNode::isURIResource)
        .map(node -> node.asResource().getURI())
        .filter(uri -> uri.startsWith(BASE + "/.well-known/genid/"))
        .distinct()
        .sorted()
        .toList();
  }

  @Test
  void skolemizationYieldsStableIrisAcrossTwoIdenticalQueries() throws Exception {
    String first =
        mockMvc
            .perform(get("/doc/x").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String second =
        mockMvc
            .perform(get("/doc/x").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

    // Two runs of the same query, each with a fresh blank node label, yield the same Skolem IRI.
    List<String> firstIris = genidIrisOf(parse(first));
    assertThat(firstIris).hasSize(1);
    assertThat(firstIris.get(0)).isEqualTo(BASE + "/.well-known/genid/" + KNOWN_ID);
    assertThat(genidIrisOf(parse(second))).isEqualTo(firstIris);
    // No blank node survives in the published RDF.
    assertThat(
            parse(first).listStatements().toList().stream()
                .anyMatch(
                    statement -> statement.getSubject().isAnon() || statement.getObject().isAnon()))
        .isFalse();
  }

  @Test
  void theHtmlPageCarriesTheSkolemIriToo() throws Exception {
    mockMvc
        .perform(get("/doc/x").with(serverName("data.example.org")).accept("text/html"))
        .andExpect(status().isOk())
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                .string(
                    org.hamcrest.Matchers.containsString(BASE + "/.well-known/genid/" + KNOWN_ID)));
  }

  @Test
  void theGenidEndpointAnswers200ForAKnownId() throws Exception {
    mockMvc
        .perform(
            get("/.well-known/genid/" + KNOWN_ID)
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isOk());
  }

  @Test
  void theGenidEndpointAnswers404ForAnUnknownId() throws Exception {
    mockMvc
        .perform(
            get("/.well-known/genid/0000000000000000")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isNotFound());
  }
}
