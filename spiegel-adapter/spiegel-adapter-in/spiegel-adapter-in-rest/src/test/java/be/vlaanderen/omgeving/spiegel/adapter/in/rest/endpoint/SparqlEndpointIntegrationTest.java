package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Feature 008 (FR-SPARQL-01/02, FR-META-03, ADR 0011): a {@code sparql} endpoint answers a service
 * description without a query and runs policy-checked caller's queries on its data source — GET and
 * POST, result formats negotiated, {@code SERVICE} and updates refused with {@code 400}.
 */
@SpringBootTest(
    classes = SparqlEndpointIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class SparqlEndpointIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String SPARQL = "/sparql";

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
      QueryPort port =
          (userContext, query, timeout, maxResults) -> {
            if (query.contains("ASK")) {
              return QueryResult.ask(true);
            }
            if (query.toUpperCase().contains("SELECT")) {
              SimpleRDF rdf = new SimpleRDF();
              Map<String, org.apache.commons.rdf.api.RDFTerm> row = new java.util.LinkedHashMap<>();
              row.put("s", rdf.createIRI("https://data.example.org/id/organisatie/42"));
              row.put("label", rdf.createLiteral("Organisatie 42", "nl"));
              return QueryResult.select(List.of(row));
            }
            SimpleRDF rdf = new SimpleRDF();
            Graph graph = rdf.createGraph();
            graph.add(
                rdf.createIRI("https://data.example.org/id/organisatie/42"),
                rdf.createIRI("http://www.w3.org/1999/02/22-rdf-syntax-ns#type"),
                rdf.createIRI("https://data.example.org/ns/co#Organisatie"));
            return QueryResult.graph(QueryResult.Form.CONSTRUCT, graph);
          };
      return Map.of("store", new DataSourceBinding(port, Duration.ofSeconds(10), 1000));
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

  @Test
  void serviceDescriptionIsServedWithoutAQuery() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(SPARQL).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("sd:Service").contains("SPARQL11Query");
    assertThat(body).contains(BASE + SPARQL);
    assertThat(body).contains(BASE + "/.well-known/void");
  }

  @Test
  void serviceDescriptionIsHtmlByDefault() throws Exception {
    mockMvc
        .perform(get(SPARQL).with(serverName("data.example.org")))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/html"));
  }

  @Test
  void selectQueryAnswersSparqlJsonByDefault() throws Exception {
    mockMvc
        .perform(
            get(SPARQL)
                .with(serverName("data.example.org"))
                .param("query", "SELECT ?s ?label WHERE { ?s ?p ?label }"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("application/sparql-results+json"))
        .andExpect(jsonPath("$.head.vars[0]").value("s"))
        .andExpect(jsonPath("$.results.bindings[0].s.value").value(BASE + "/id/organisatie/42"))
        .andExpect(jsonPath("$.results.bindings[0].label['xml:lang']").value("nl"));
  }

  @Test
  void askQueryAnswersBoolean() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .param("query", "ASK { ?s ?p ?o }")
                    .accept("application/sparql-results+json"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("\"boolean\":true");
  }

  @Test
  void constructQueryAnswersTurtle() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .param("query", "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o }")
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("Organisatie");
  }

  @Test
  void selectQueryCanAnswerCsv() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .param("query", "SELECT ?s WHERE { ?s ?p ?o }")
                    .accept("text/csv"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/csv"))
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).startsWith("s,label\n");
  }

  @Test
  void postFormEncodedRunsTheQuery() throws Exception {
    mockMvc
        .perform(
            post(SPARQL)
                .with(serverName("data.example.org"))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("query", "ASK { ?s ?p ?o }"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("application/sparql-results+json"));
  }

  @Test
  void postDirectQueryBodyRunsTheQuery() throws Exception {
    mockMvc
        .perform(
            post(SPARQL)
                .with(serverName("data.example.org"))
                .contentType("application/sparql-query")
                .content("ASK { ?s ?p ?o }"))
        .andExpect(status().isOk());
  }

  @Test
  void serviceClauseIsRefusedWith400() throws Exception {
    mockMvc
        .perform(
            get(SPARQL)
                .with(serverName("data.example.org"))
                .param("query", "SELECT * { SERVICE <http://internal/sparql> { ?s ?p ?o } }")
                .accept("application/sparql-results+json"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
  }

  @Test
  void serviceInSubqueryIsRefusedWith400() throws Exception {
    mockMvc
        .perform(
            get(SPARQL)
                .with(serverName("data.example.org"))
                .param(
                    "query",
                    "SELECT * { { SELECT * { SERVICE <http://internal/sparql> { ?s ?p ?o } } } }")
                .accept("application/sparql-results+json"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void serviceInExistsIsRefusedWith400() throws Exception {
    mockMvc
        .perform(
            get(SPARQL)
                .with(serverName("data.example.org"))
                .param(
                    "query",
                    "SELECT * { ?s ?p ?o FILTER EXISTS { SERVICE <http://internal/sparql> { ?s ?p ?o } } }")
                .accept("application/sparql-results+json"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void updateIsRefusedWith400() throws Exception {
    mockMvc
        .perform(
            get(SPARQL)
                .with(serverName("data.example.org"))
                .param("query", "INSERT DATA { ?s ?p ?o }")
                .accept("application/sparql-results+json"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void tenantPrefixParsesWithoutDeclaration() throws Exception {
    // skos: is configured as a tenant prefix; the query parses and runs without a PREFIX line.
    mockMvc
        .perform(
            get(SPARQL)
                .with(serverName("data.example.org"))
                .param("query", "SELECT ?s WHERE { ?s skos:prefLabel ?o }")
                .accept("application/sparql-results+json"))
        .andExpect(status().isOk());
  }

  @Test
  void unacceptableResultFormatIs406() throws Exception {
    mockMvc
        .perform(
            get(SPARQL)
                .with(serverName("data.example.org"))
                .param("query", "SELECT ?s WHERE { ?s ?p ?o }")
                .accept("image/png"))
        .andExpect(status().isNotAcceptable());
  }
}
