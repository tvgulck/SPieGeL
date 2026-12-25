package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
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
 * Feature 021 (FR-HTML-17, ADR 0019 decisions 6 and 7): every HTML page carries Open Graph tags
 * ({@code og:title}, {@code og:description}, {@code og:url}, {@code og:type}) for link previews,
 * and a separate schema.org JSON-LD block — a second {@code <script type="application/ld+json">}
 * with its own id, next to the domain's own embed of feature 017 — that search engines understand:
 * {@code schema:Dataset} and {@code schema:DataCatalog} translated from the DCAT facts, {@code
 * schema:DefinedTerm} and {@code schema:DefinedTermSet} from SKOS, and a generic block with {@code
 * name}, {@code description}, {@code url} and {@code identifier} for any other page.
 */
@SpringBootTest(
    classes = SchemaOrgAndOpenGraphIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class SchemaOrgAndOpenGraphIntegrationTest {

  private static final String BASE = "https://data.example.org";

  private static final String LICENCE = "https://creativecommons.org/licenses/by/4.0/";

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
                      EndpointConfiguration.Kind.PORTAL, "/portal", null, 0, null),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}")),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              new TenantConfiguration.DatasetMetadata(
                  "Example domain",
                  "An example domain for tests",
                  null,
                  URI.create(LICENCE),
                  null,
                  null,
                  null,
                  null),
              "store",
              Map.of(),
              List.of("nl"),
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
          new DataSourceBinding(
              (userContext, query, timeout, maxResults) ->
                  be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult.select(List.of()),
              Duration.ofSeconds(10),
              1000));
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
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        String concept = spResource.variables().get("concept");
        String id = spResource.variables().get("id");
        if (concept == null || id == null) {
          throw new ResourceNotFoundException(spResource);
        }
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        IRI resource = rdf.createIRI(BASE + "/id/" + concept + "/" + id);
        switch (concept) {
          case "concept" -> {
            // A skos:Concept: the schema.org block becomes a schema:DefinedTerm.
            graph.add(
                resource,
                rdf.createIRI("http://www.w3.org/1999/02/22-rdf-syntax-ns#type"),
                rdf.createIRI("http://www.w3.org/2004/02/skos/core#Concept"));
            graph.add(
                resource,
                rdf.createIRI("http://www.w3.org/2004/02/skos/core#prefLabel"),
                rdf.createLiteral("Testconcept", "nl"));
            graph.add(
                resource,
                rdf.createIRI("http://www.w3.org/2004/02/skos/core#inScheme"),
                rdf.createIRI(BASE + "/id/scheme"));
            graph.add(
                resource,
                rdf.createIRI("http://purl.org/dc/terms/description"),
                rdf.createLiteral("Een testconcept", "nl"));
          }
          case "organisatie" ->
              graph.add(
                  resource,
                  rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label"),
                  rdf.createLiteral("Organisatie " + id, "nl"));
          default -> throw new ResourceNotFoundException(spResource);
        }
        return graph;
      };
    }
  }

  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
  }

  /** Asserts that the page carries the Open Graph tag {@code <meta property="…" content="…">}. */
  private static void assertOgTag(String body, String property, String content) {
    assertThat(body)
        .as("Open Graph tag %s", property)
        .contains("<meta property=\"" + property + "\" content=\"" + content + "\">");
  }

  /**
   * The content of the separate schema.org JSON-LD block (the script with id {@code schema-org}).
   */
  private static String schemaOrgBlock(String body) {
    String open = "<script id=\"schema-org\" type=\"application/ld+json\">";
    int start = body.indexOf(open);
    assertThat(start).as("the separate schema.org block is present").isGreaterThanOrEqualTo(0);
    int end = body.indexOf("</script>", start);
    assertThat(end).as("the schema.org block is closed").isGreaterThan(start);
    return body.substring(start + open.length(), end);
  }

  @Test
  void documentPageHasOpenGraphTagsAndDefinedTermBlock() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/concept/42").with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // The Open Graph tags for link previews.
    assertOgTag(body, "og:title", "Testconcept");
    assertOgTag(body, "og:description", "Een testconcept");
    assertOgTag(body, "og:url", BASE + "/doc/concept/42");
    assertOgTag(body, "og:type", "article");
    // The domain's own JSON-LD embed of feature 017 is still there, as a separate block.
    assertThat(body).contains("<script type=\"application/ld+json\">");
    // The separate schema.org block: a skos:Concept becomes a schema:DefinedTerm.
    String schemaOrg = schemaOrgBlock(body);
    assertThat(schemaOrg)
        .contains("\"@context\":\"https://schema.org\"")
        .contains("\"@type\":\"DefinedTerm\"")
        .contains("\"name\":\"Testconcept\"")
        .contains("\"description\":\"Een testconcept\"")
        .contains("\"url\":\"" + BASE + "/doc/concept/42\"")
        .contains("\"identifier\":\"" + BASE + "/id/concept/42\"")
        .contains("\"inDefinedTermSet\":\"" + BASE + "/id/scheme\"");
  }

  @Test
  void documentPageOfOtherResourceHasGenericSchemaOrgBlock() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/organisatie/7").with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertOgTag(body, "og:title", "Organisatie 7");
    // Without a description, the title serves as the og:description summary.
    assertOgTag(body, "og:description", "Organisatie 7");
    assertOgTag(body, "og:url", BASE + "/doc/organisatie/7");
    assertOgTag(body, "og:type", "article");
    // A resource that is no dataset, catalogue or SKOS term gets a generic block.
    String schemaOrg = schemaOrgBlock(body);
    assertThat(schemaOrg)
        .contains("\"@context\":\"https://schema.org\"")
        .contains("\"name\":\"Organisatie 7\"")
        .contains("\"url\":\"" + BASE + "/doc/organisatie/7\"")
        .contains("\"identifier\":\"" + BASE + "/id/organisatie/7\"")
        .doesNotContain("\"@type\"")
        .doesNotContain("\"description\"");
  }

  @Test
  void frontPageHasOpenGraphTagsAndDatasetBlock() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/").with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertOgTag(body, "og:title", "Example domain");
    assertOgTag(body, "og:description", "An example domain for tests");
    assertOgTag(body, "og:url", BASE + "/");
    assertOgTag(body, "og:type", "website");
    // The front page embeds the dataset description: a schema:Dataset from the DCAT facts.
    String schemaOrg = schemaOrgBlock(body);
    assertThat(schemaOrg)
        .contains("\"@type\":\"Dataset\"")
        .contains("\"name\":\"Example domain\"")
        .contains("\"description\":\"An example domain for tests\"")
        .contains("\"url\":\"" + BASE + "/\"")
        .contains("\"identifier\":\"" + BASE + "/.well-known/void\"")
        .contains("\"license\":\"" + LICENCE + "\"");
  }

  @Test
  void wellKnownPageHasOpenGraphTagsAndDatasetBlock() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/.well-known/void").with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertOgTag(body, "og:title", "Example domain");
    assertOgTag(body, "og:description", "An example domain for tests");
    assertOgTag(body, "og:url", BASE + "/.well-known/void");
    assertOgTag(body, "og:type", "website");
    String schemaOrg = schemaOrgBlock(body);
    assertThat(schemaOrg)
        .contains("\"@type\":\"Dataset\"")
        .contains("\"name\":\"Example domain\"")
        .contains("\"url\":\"" + BASE + "/.well-known/void\"")
        .contains("\"identifier\":\"" + BASE + "/.well-known/void\"")
        .contains("\"license\":\"" + LICENCE + "\"");
  }

  @Test
  void portalPageHasOpenGraphTagsAndDataCatalogBlock() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/portal").with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertOgTag(body, "og:title", "Example domain");
    assertOgTag(body, "og:description", "An example domain for tests");
    assertOgTag(body, "og:url", BASE + "/portal");
    assertOgTag(body, "og:type", "website");
    // The portal is a dcat:Catalog: the schema.org block is a schema:DataCatalog.
    String schemaOrg = schemaOrgBlock(body);
    assertThat(schemaOrg)
        .contains("\"@type\":\"DataCatalog\"")
        .contains("\"name\":\"Example domain\"")
        .contains("\"url\":\"" + BASE + "/portal\"")
        .contains("\"identifier\":\"" + BASE + "/portal\"");
  }
}
