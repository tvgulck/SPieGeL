package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResultStream;
import be.vlaanderen.omgeving.spiegel.application.port.out.StreamingQueryPort;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.api.Triple;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Feature 081 (NFR-PERF-03, ADR 0109): a {@code sparql} endpoint whose data source port can stream
 * answers a SELECT and a CONSTRUCT in the incrementally written formats as the results arrive —
 * through the whole dispatcher, so without a {@code Content-Length} — while ASK, HEAD, HTML, the
 * service description, the formats that need the whole graph and the policy refusals keep their
 * existing behaviour.
 */
@SpringBootTest(
    classes = SparqlStreamingIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class SparqlStreamingIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String SPARQL = "/sparql";
  private static final String SELECT = "SELECT ?s ?label WHERE { ?s ?p ?label }";
  private static final String CONSTRUCT = "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o }";

  @Autowired private MockMvc mockMvc;
  @Autowired private Map<String, DataSourceBinding> dataSourceBindings;

  private RecordingStreamingPort port;

  @BeforeEach
  void resetPort() {
    port = (RecordingStreamingPort) dataSourceBindings.get("store").queryPort();
    port.reset();
  }

  /**
   * A port that can stream: it counts which path was taken and answers both paths with the same
   * result, so a test can see which one the handler chose.
   */
  static final class RecordingStreamingPort implements StreamingQueryPort {
    final AtomicInteger executeCalls = new AtomicInteger();
    final AtomicInteger streamingCalls = new AtomicInteger();
    private final SimpleRDF rdf = new SimpleRDF();

    void reset() {
      executeCalls.set(0);
      streamingCalls.set(0);
    }

    private Map<String, RDFTerm> row() {
      Map<String, RDFTerm> row = new java.util.LinkedHashMap<>();
      row.put("s", rdf.createIRI(BASE + "/id/organisatie/42"));
      row.put("label", rdf.createLiteral("Organisatie 42", "nl"));
      return row;
    }

    private Triple triple() {
      return rdf.createTriple(
          rdf.createIRI(BASE + "/id/organisatie/42"),
          rdf.createIRI("http://www.w3.org/1999/02/22-rdf-syntax-ns#type"),
          rdf.createIRI(BASE + "/ns/co#Organisatie"));
    }

    @Override
    public QueryResult execute(
        UserContext userContext, String query, Duration timeout, int maxResults) {
      executeCalls.incrementAndGet();
      if (query.contains("ASK")) {
        return QueryResult.ask(true);
      }
      if (query.toUpperCase().contains("SELECT")) {
        return QueryResult.select(List.of(row()));
      }
      org.apache.commons.rdf.api.Graph graph = rdf.createGraph();
      graph.add(triple());
      return QueryResult.graph(QueryResult.Form.CONSTRUCT, graph);
    }

    @Override
    public QueryResultStream executeStreaming(
        UserContext userContext, String query, Duration timeout, int maxResults) {
      streamingCalls.incrementAndGet();
      if (query.toUpperCase().contains("SELECT")) {
        return new QueryResultStream() {
          private boolean read;

          @Override
          public QueryResult.Form form() {
            return QueryResult.Form.SELECT;
          }

          @Override
          public List<String> variables() {
            return List.of("s", "label");
          }

          @Override
          public boolean askResult() {
            return false;
          }

          @Override
          public boolean hasNext() {
            return !read;
          }

          @Override
          public Map<String, RDFTerm> nextRow() {
            read = true;
            return row();
          }

          @Override
          public Triple nextTriple() {
            throw new IllegalStateException("A SELECT stream has no triples");
          }

          @Override
          public boolean truncated() {
            return false;
          }

          @Override
          public void close() {}
        };
      }
      return new QueryResultStream() {
        private boolean read;

        @Override
        public QueryResult.Form form() {
          return QueryResult.Form.CONSTRUCT;
        }

        @Override
        public List<String> variables() {
          return List.of();
        }

        @Override
        public boolean askResult() {
          return false;
        }

        @Override
        public boolean hasNext() {
          return !read;
        }

        @Override
        public Map<String, RDFTerm> nextRow() {
          throw new IllegalStateException("A graph stream has no rows");
        }

        @Override
        public Triple nextTriple() {
          read = true;
          return triple();
        }

        @Override
        public boolean truncated() {
          return false;
        }

        @Override
        public void close() {}
      };
    }
  }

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
                      EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of("skos", "http://www.w3.org/2004/02/skos/core#"),
              new TenantConfiguration.DatasetMetadata(
                  "Example domain",
                  null,
                  null,
                  URI.create("https://example.org/licence"),
                  null,
                  null,
                  null,
                  null),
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
      return new WebAdapterConfiguration(List.of(example), List.of());
    }

    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      return Map.of(
          "store",
          new DataSourceBinding(new RecordingStreamingPort(), Duration.ofSeconds(10), 1000));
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

  private static String bodyOf(MvcResult result) throws Exception {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  @Test
  void selectStreamsSparqlJsonAsTheRowsArrive() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(SPARQL).with(serverName("data.example.org")).param("query", SELECT))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/sparql-results+json"))
            .andExpect(jsonPath("$.head.vars[0]").value("s"))
            .andExpect(jsonPath("$.results.bindings[0].s.value").value(BASE + "/id/organisatie/42"))
            .andExpect(jsonPath("$.results.bindings[0].label['xml:lang']").value("nl"))
            .andReturn();
    assertThat(port.streamingCalls.get()).isEqualTo(1);
    assertThat(port.executeCalls.get()).isEqualTo(0);
    // A streamed answer is chunked: it carries no Content-Length, unlike the materialised path.
    assertThat(result.getResponse().getHeader(HttpHeaders.CONTENT_LENGTH)).isNull();
  }

  @Test
  void selectStreamsCsv() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .param("query", SELECT)
                    .accept("text/csv"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/csv"))
            .andReturn();
    assertThat(bodyOf(result))
        .startsWith("s,label\n")
        .contains(BASE + "/id/organisatie/42")
        .contains("Organisatie 42");
    assertThat(result.getResponse().getHeader(HttpHeaders.CONTENT_LENGTH)).isNull();
    assertThat(result.getResponse().getHeader(HttpHeaders.VARY)).isEqualTo("Accept");
    assertThat(port.streamingCalls.get()).isEqualTo(1);
  }

  @Test
  void selectStreamsSparqlResultsXml() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .param("query", SELECT)
                    .accept("application/sparql-results+xml"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/sparql-results+xml"))
            .andReturn();
    assertThat(bodyOf(result))
        .contains("<sparql xmlns=\"http://www.w3.org/2005/sparql-results#\">")
        .contains("<variable name=\"s\"/>")
        .contains("<result>")
        .contains("Organisatie 42");
    assertThat(port.streamingCalls.get()).isEqualTo(1);
  }

  @Test
  void selectStreamsOnAFormEncodedPost() throws Exception {
    mockMvc
        .perform(
            post(SPARQL)
                .with(serverName("data.example.org"))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("query", SELECT))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("application/sparql-results+json"))
        .andExpect(jsonPath("$.results.bindings[0].s.value").value(BASE + "/id/organisatie/42"));
    assertThat(port.streamingCalls.get()).isEqualTo(1);
  }

  @Test
  void constructStreamsTurtleThatParses() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .param("query", CONSTRUCT)
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    assertThat(port.streamingCalls.get()).isEqualTo(1);
    assertThat(port.executeCalls.get()).isEqualTo(0);
    assertThat(result.getResponse().getHeader(HttpHeaders.CONTENT_LENGTH)).isNull();
    // The streamed body is valid Turtle with the constructed triple.
    Model model = ModelFactory.createDefaultModel();
    RDFDataMgr.read(
        model,
        new ByteArrayInputStream(bodyOf(result).getBytes(StandardCharsets.UTF_8)),
        Lang.TURTLE);
    assertThat(model.size()).isEqualTo(1);
    assertThat(bodyOf(result)).contains("Organisatie");
  }

  @Test
  void constructStreamsNTriplesThatParse() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .param("query", CONSTRUCT)
                    .accept("application/n-triples"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/n-triples"))
            .andReturn();
    assertThat(port.streamingCalls.get()).isEqualTo(1);
    Model model = ModelFactory.createDefaultModel();
    RDFDataMgr.read(
        model,
        new ByteArrayInputStream(bodyOf(result).getBytes(StandardCharsets.UTF_8)),
        Lang.NTRIPLES);
    assertThat(model.size()).isEqualTo(1);
  }

  @Test
  void constructInJsonLdKeepsTheMaterialisedPath() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .param("query", CONSTRUCT)
                    .accept("application/ld+json"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/ld+json"))
            .andReturn();
    assertThat(port.streamingCalls.get()).isEqualTo(0);
    assertThat(port.executeCalls.get()).isEqualTo(1);
    // The materialised path still answers with the Content-Length of FR-CN-09.
    assertThat(result.getResponse().getHeader(HttpHeaders.CONTENT_LENGTH)).isNotNull();
  }

  @Test
  void askKeepsTheMaterialisedPath() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .param("query", "ASK { ?s ?p ?o }")
                    .accept("application/sparql-results+json"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(bodyOf(result)).contains("\"boolean\":true");
    assertThat(port.streamingCalls.get()).isEqualTo(0);
    assertThat(port.executeCalls.get()).isEqualTo(1);
  }

  @Test
  void headKeepsTheMaterialisedPathWithTheGetContentLength() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                head(SPARQL)
                    .with(serverName("data.example.org"))
                    .param("query", SELECT)
                    .accept("application/sparql-results+json"))
            .andExpect(status().isOk())
            .andExpect(content().string(""))
            .andReturn();
    assertThat(port.streamingCalls.get()).isEqualTo(0);
    assertThat(port.executeCalls.get()).isEqualTo(1);
    assertThat(result.getResponse().getHeader(HttpHeaders.CONTENT_LENGTH)).isNotNull();
  }

  @Test
  void aBrowserStillGetsTheEditorPage() throws Exception {
    mockMvc
        .perform(
            get(SPARQL)
                .with(serverName("data.example.org"))
                .param("query", SELECT)
                .accept("text/html"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/html"));
    assertThat(port.streamingCalls.get()).isEqualTo(0);
    assertThat(port.executeCalls.get()).isEqualTo(1);
  }

  @Test
  void theServiceDescriptionIsUnchanged() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(SPARQL).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    assertThat(bodyOf(result)).contains("sd:Service").contains("SPARQL11Query");
    assertThat(port.streamingCalls.get()).isEqualTo(0);
    assertThat(port.executeCalls.get()).isEqualTo(0);
  }

  @Test
  void anUnacceptableResultFormatIsStill406() throws Exception {
    mockMvc
        .perform(
            get(SPARQL)
                .with(serverName("data.example.org"))
                .param("query", SELECT)
                .accept("image/png"))
        .andExpect(status().isNotAcceptable());
    // The streaming path is not taken. The query itself still runs before the format check fails,
    // exactly as on the materialised path — that order is pre-existing and unchanged here.
    assertThat(port.streamingCalls.get()).isEqualTo(0);
    assertThat(port.executeCalls.get()).isEqualTo(1);
  }

  @Test
  void aPolicyViolationIsStillRefusedBeforeAnythingRuns() throws Exception {
    mockMvc
        .perform(
            get(SPARQL)
                .with(serverName("data.example.org"))
                .param("query", "SELECT * { SERVICE <http://internal/sparql> { ?s ?p ?o } }")
                .accept("application/sparql-results+json"))
        .andExpect(status().isBadRequest());
    assertThat(port.streamingCalls.get()).isEqualTo(0);
    assertThat(port.executeCalls.get()).isEqualTo(0);
  }
}
