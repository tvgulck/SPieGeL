package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import org.apache.commons.rdf.simple.SimpleRDF;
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
 * Feature 014 (FR-SPARQL-03/04): the {@code /sparql} page in HTML is an editor — a form pre-filled
 * with the default or example query, the tenant's prefixes as {@code PREFIX} lines and the tenant's
 * example queries with a URL that opens each in the editor. A query run from the browser (an {@code
 * Accept} header that asks for HTML) answers with the results as a table with clickable IRIs;
 * without an {@code Accept} header the SPARQL protocol default stays SPARQL JSON. The service
 * description publishes the tenant's prefixes as SHACL {@code sh:prefix}/{@code sh:namespace}
 * declarations, and the front page lists the example queries.
 */
@SpringBootTest(
    classes = SparqlEditorIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class SparqlEditorIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String SPARQL = "/sparql";
  private static final String EXAMPLE_QUERY = "SELECT ?s WHERE { ?s a ?type } LIMIT 10";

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
                  new EndpointConfiguration(EndpointConfiguration.Kind.PAGE, "/", null, 0, null),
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
              List.of(
                  new TenantConfiguration.ExampleQuery(
                      "Count by type", "Count the resources per type.", EXAMPLE_QUERY)),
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
            SimpleRDF rdf = new SimpleRDF();
            Map<String, org.apache.commons.rdf.api.RDFTerm> row = new java.util.LinkedHashMap<>();
            row.put("s", rdf.createIRI(BASE + "/id/organisatie/42"));
            row.put("label", rdf.createLiteral("Organisatie 42", "nl"));
            return QueryResult.select(List.of(row));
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
  void sparqlPageIsTheEditorByDefault() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(SPARQL).with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string("Content-Language", "nl"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // The form is pre-filled with the first example query.
    assertThat(body).contains("<form").contains("name=\"query\"").contains("SELECT ?s WHERE");
    // The tenant's prefixes are offered as PREFIX lines.
    assertThat(body).contains("PREFIX skos: &lt;http://www.w3.org/2004/02/skos/core#&gt;");
    // The example query is listed with its URL.
    assertThat(body).contains("Count by type").contains(SPARQL + "?query=");
  }

  @Test
  void queryFromTheBrowserAnswersAnHtmlResultsTableWithClickableIris() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .param("query", "SELECT ?s ?label WHERE { ?s ?p ?label }")
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // The editor stays pre-filled with the run query.
    assertThat(body).contains("SELECT ?s ?label WHERE");
    // The results are a table; the IRI is a link.
    assertThat(body).contains("<table").contains("?s").contains("?label");
    assertThat(body).contains("href=\"" + BASE + "/id/organisatie/42\"");
    assertThat(body).contains("Organisatie 42");
  }

  @Test
  void askFromTheBrowserAnswersHtmlWithTheBoolean() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .param("query", "ASK { ?s ?p ?o }")
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("true");
  }

  @Test
  void queryWithoutAcceptHeaderStaysSparqlJson() throws Exception {
    mockMvc
        .perform(
            get(SPARQL)
                .with(serverName("data.example.org"))
                .param("query", "SELECT ?s ?label WHERE { ?s ?p ?label }"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("application/sparql-results+json"));
  }

  @Test
  void serviceDescriptionPublishesThePrefixesAsShaclDeclarations() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(SPARQL).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("sh:PrefixDeclaration").contains("sh:prefix").contains("\"skos\"");
    assertThat(body).contains("http://www.w3.org/2004/02/skos/core#");
  }

  @Test
  void frontPageListsTheExampleQueries() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/").with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // Feature 084 (ADR 0112): the default language nl renders the Dutch link prefix on purpose;
    // the example's own name is tenant data and stays as configured.
    assertThat(body)
        .contains("Voorbeeld: Count by type")
        .contains(SPARQL + "?query=")
        .doesNotContain("Example: Count by type");
  }

  @Test
  void editorPageLanguageIsNegotiated() throws Exception {
    mockMvc
        .perform(get(SPARQL).with(serverName("data.example.org")).param("lang", "en"))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Language", "en"));
  }

  @Test
  void theSparqlPageCarriesItsStructuralAccessibility() throws Exception {
    // Feature 089 (ADR 0117, decision 1/4; AC-2.1, AC-4.1/AC-4.2): the SPARQL endpoint page offers
    // a skip link whose text comes from the bundles, declares a language equal to
    // Content-Language, and carries no inline executable script. The results table holds only
    // column headers, so the property-table rule does not apply to it.
    MvcResult editor =
        mockMvc
            .perform(get(SPARQL).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    HtmlStructureAsserts.assertAccessiblePage(editor);

    MvcResult results =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .param("query", "SELECT ?s ?label WHERE { ?s ?p ?label }")
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    HtmlStructureAsserts.assertAccessiblePage(results);
    HtmlStructureAsserts.assertTableStructure(results);
  }
}
