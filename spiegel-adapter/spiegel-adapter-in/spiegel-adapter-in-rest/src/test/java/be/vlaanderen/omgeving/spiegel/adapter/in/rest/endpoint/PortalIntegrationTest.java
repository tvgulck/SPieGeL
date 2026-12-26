package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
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
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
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
 * Feature 019 (FR-HTML-08): a {@code portal} endpoint on the umbrella domain lists every published
 * domain of the deployment — from the tenant configuration — with its name, a short description and
 * a link to its own front page; as RDF the same list is a {@code dcat:Catalog} whose datasets are
 * the domains.
 */
@SpringBootTest(
    classes = PortalIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class PortalIntegrationTest {

  private static final String UMBRELLA = "https://data.example.org";
  private static final String DOMAIN = "https://data.imjv.example.org";

  /** The number of queries the shared "store" QueryPort stub has run (security review turn 1). */
  private static final AtomicInteger PORTAL_QUERY_CALLS = new AtomicInteger();

  /** The caller contexts the shared "store" QueryPort stub has seen (security review turn 1). */
  private static final List<UserContext> PORTAL_QUERY_CONTEXTS = new CopyOnWriteArrayList<>();

  /** The query texts the shared "store" QueryPort stub has seen (security review turn 1). */
  private static final List<String> PORTAL_QUERY_TEXTS = new CopyOnWriteArrayList<>();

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
      TenantConfiguration umbrella =
          tenant(
              "algemeen",
              UMBRELLA,
              "data.example.org",
              "Umbrella portal",
              "All domains",
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.PORTAL, "/portal", null, 0, null),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}")),
              null,
              null);
      TenantConfiguration imjv =
          tenant(
              "imjv",
              DOMAIN,
              "data.imjv.example.org",
              "IMJV domain",
              "Air data",
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}")),
              null,
              null);
      // Security review turn 1 (item 5): a configuration-mode portal (portal-source unset) with a
      // resolvable default binding and an explicit portal query, to measure whether the HTML serve
      // path actually runs the catalogue query.
      TenantConfiguration measure =
          tenant(
              "measure",
              "https://data.measure.example.org",
              "data.measure.example.org",
              "Measure domain",
              "Measurement tenant",
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.PORTAL, "/portal", null, 0, null)),
              null,
              "SELECT ?s ?title ?description WHERE { ?s a <https://example.org/Domain> }");
      return new WebAdapterConfiguration(List.of(umbrella, imjv, measure), List.of());
    }

    private static TenantConfiguration tenant(
        String id,
        String base,
        String host,
        String title,
        String description,
        List<EndpointConfiguration> endpoints,
        String portalSource,
        String portalQuery) {
      return new TenantConfiguration(
          id,
          URI.create(base),
          host,
          null,
          endpoints,
          null,
          List.of(),
          List.of(),
          TenantConfiguration.DEFAULT_PAGE_SIZE,
          Map.of(),
          new TenantConfiguration.DatasetMetadata(
              title, description, null, null, null, null, null, null),
          "store",
          Map.of(),
          List.of("nl"),
          List.of(),
          List.of(),
          List.of(),
          portalSource,
          portalQuery,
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
    }

    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      return Map.of(
          "store",
          new DataSourceBinding(
              (userContext, query, timeout, maxResults) -> {
                PORTAL_QUERY_CALLS.incrementAndGet();
                PORTAL_QUERY_CONTEXTS.add(userContext);
                PORTAL_QUERY_TEXTS.add(query);
                return be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult.select(
                    List.of());
              },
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
   * FR-CN-09 (feature 067): the HEAD answer of a GET carries the GET's {@code Content-Length} and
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
  void portalListsEveryPublishedDomainAsHtml() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/portal").with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string("Content-Language", "nl"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .contains("Umbrella portal")
        .contains("href=\"" + UMBRELLA + "/\"")
        .contains("href=\"" + DOMAIN + "/\"")
        .contains("IMJV domain")
        .contains("Air data");
  }

  @Test
  void portalAsRdfIsACatalogOfDomains() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/portal").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .contains("dcat:Catalog")
        .contains("dcat:dataset")
        .contains(DOMAIN + "/")
        .contains("IMJV domain")
        .contains("dcat:landingPage");
  }

  @Test
  void headPortalCarriesTheGetContentLengthAndAnEmptyBody() throws Exception {
    // FR-CN-09 (feature 067): a HEAD on the portal answers the Content-Length of the GET — as an
    // HTML page and as an RDF dcat:Catalog — and an empty body.
    assertHeadCarriesTheGetContentLengthAndAnEmptyBody("/portal", "text/html");
    assertHeadCarriesTheGetContentLengthAndAnEmptyBody("/portal", "text/turtle");
  }

  @Test
  void configurationModePortalHtmlRunsTheCatalogueQueryOnceOnTheDefaultBinding() throws Exception {
    // Security review turn 1 (item 5) measurement: with portal-source unset (configuration mode)
    // and a resolvable default binding, does the HTML serve path actually run the catalogue
    // query? The measuring tenant has its own portal handler with a fresh per-boot discovery
    // cache, and no other test requests its host.
    PORTAL_QUERY_CONTEXTS.clear();
    PORTAL_QUERY_TEXTS.clear();
    int before = PORTAL_QUERY_CALLS.get();
    mockMvc
        .perform(get("/portal").with(serverName("data.measure.example.org")).accept("text/html"))
        .andExpect(status().isOk());
    assertThat(PORTAL_QUERY_CALLS.get() - before)
        .as("the first HTML serve runs the catalogue query exactly once")
        .isEqualTo(1);
    mockMvc
        .perform(get("/portal").with(serverName("data.measure.example.org")).accept("text/html"))
        .andExpect(status().isOk());
    assertThat(PORTAL_QUERY_CALLS.get() - before)
        .as("the second HTML serve uses the per-boot discovery cache")
        .isEqualTo(1);
    assertThat(PORTAL_QUERY_CONTEXTS)
        .as("the catalogue query runs anonymously at the public level")
        .allSatisfy(
            context -> {
              assertThat(context.username()).isEqualTo("anonymous");
              assertThat(context.roles()).isEmpty();
              assertThat(context.accessLevel()).isEqualTo("public");
            });
    assertThat(PORTAL_QUERY_TEXTS)
        .as("the query that runs is the tenant's portal query")
        .containsExactly(
            "SELECT ?s ?title ?description WHERE { ?s a <https://example.org/Domain> }");
  }
}
