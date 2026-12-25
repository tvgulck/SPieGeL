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
import be.vlaanderen.omgeving.spiegel.application.port.out.SearchHit;
import be.vlaanderen.omgeving.spiegel.application.port.out.SearchPort;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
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
 * Feature 035 (FR-SRCH-01): the {@code search} endpoint answers {@code GET /search?q=…} with an
 * HTML results page — the search form plus the matching resources, each linking to its subject URI
 * and labelled — and, for an RDF Accept header, a minimal hydra:Collection. The search runs at the
 * public access level through the {@link SearchPort}, bounded and cached per boot per keyword. An
 * empty {@code q} shows just the form; without a data source the page says clearly that search is
 * unavailable; an unknown tenant host gets the 404 of the fallback.
 */
@SpringBootTest(
    classes = SearchIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class SearchIntegrationTest {

  private static final String BASE = "https://data.example.org";

  /** The number of searches the stub port has run; the handler caches per boot per keyword. */
  private static final AtomicInteger SEARCH_CALLS = new AtomicInteger();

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
                      EndpointConfiguration.Kind.SEARCH, "/search", null, 0, null)),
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
      TenantConfiguration withoutStore =
          new TenantConfiguration(
              "empty",
              URI.create("https://empty.example.org"),
              "empty.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.SEARCH, "/search", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              null,
              null,
              Map.of(),
              List.of(),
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
      return new WebAdapterConfiguration(List.of(example, withoutStore), List.of());
    }

    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      QueryPort port =
          (userContext, query, timeout, maxResults) -> {
            throw new UnsupportedOperationException("the stub search port is used, not this one");
          };
      return Map.of("store", new DataSourceBinding(port, Duration.ofSeconds(10), 1000));
    }

    @Bean
    Map<String, SearchPort> searchPorts() {
      SearchPort port =
          (userContext, keyword, timeout, maxResults) -> {
            SEARCH_CALLS.incrementAndGet();
            if (keyword.contains("broken")) {
              throw new RuntimeException("store exploded");
            }
            if (!keyword.contains("catalogue")) {
              return List.of();
            }
            return List.of(
                new SearchHit(BASE + "/id/catalogus/1", "Catalogue one"),
                new SearchHit(BASE + "/id/catalogus/2", null));
          };
      return Map.of("example:/search", port);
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
   * @param parameters the query parameters of both requests
   */
  private void assertHeadCarriesTheGetContentLengthAndAnEmptyBody(
      String url, String accept, Map<String, String> parameters) throws Exception {
    var getRequest = get(url).with(serverName("data.example.org"));
    var headRequest = head(url).with(serverName("data.example.org"));
    if (accept != null) {
      getRequest = getRequest.header(HttpHeaders.ACCEPT, accept);
      headRequest = headRequest.header(HttpHeaders.ACCEPT, accept);
    }
    for (Map.Entry<String, String> parameter : parameters.entrySet()) {
      getRequest = getRequest.param(parameter.getKey(), parameter.getValue());
      headRequest = headRequest.param(parameter.getKey(), parameter.getValue());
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
  void searchResultsLinkToTheirSubjects() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/search")
                    .param("q", "catalogue")
                    .with(serverName("data.example.org"))
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // The results link to their subject URIs, labelled; a hit without a label shows its URI.
    assertThat(body).contains("href=\"" + BASE + "/id/catalogus/1\"").contains("Catalogue one");
    assertThat(body).contains("href=\"" + BASE + "/id/catalogus/2\"");
    // Feature 084 (ADR 0112): the default language nl renders the Dutch heading on purpose.
    assertThat(body).contains("Resultaten voor").doesNotContain("Results for");
    // The form carries the searched keyword.
    assertThat(body).contains("name=\"q\"").contains("value=\"catalogue\"");
  }

  @Test
  void emptyQueryShowsJustTheForm() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/search").with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("name=\"q\"");
    // Feature 084 (ADR 0112): absent in both the Dutch and the English word, so the negative pin
    // cannot pass vacuously now that the default language renders Dutch.
    assertThat(body).doesNotContain("Resultaten voor").doesNotContain("Results for");
  }

  @Test
  void searchAsRdfIsAHydraCollection() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/search")
                    .param("q", "catalogue")
                    .with(serverName("data.example.org"))
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("http://www.w3.org/ns/hydra/core#Collection");
    assertThat(body).contains("http://www.w3.org/ns/hydra/core#member");
    assertThat(body).contains(BASE + "/id/catalogus/1");
  }

  @Test
  void resultsAreCachedPerBootPerKeyword() throws Exception {
    int before = SEARCH_CALLS.get();
    mockMvc
        .perform(get("/search").param("q", "cacheprobe").with(serverName("data.example.org")))
        .andExpect(status().isOk());
    mockMvc
        .perform(get("/search").param("q", "cacheprobe").with(serverName("data.example.org")))
        .andExpect(status().isOk());
    // The same keyword is served from the boot's cache: the port ran once.
    assertThat(SEARCH_CALLS.get() - before).isEqualTo(1);
  }

  @Test
  void aFailedSearchShowsANote() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/search")
                    .param("q", "broken")
                    .with(serverName("data.example.org"))
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    // Feature 084 (ADR 0112): the default language nl renders the Dutch note on purpose.
    assertThat(result.getResponse().getContentAsString())
        .contains("De zoekopdracht kon niet worden voltooid.")
        .doesNotContain("Search could not be completed");
  }

  @Test
  void searchWithoutADataSourceShowsUnavailable() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/search")
                    .param("q", "catalogue")
                    .with(serverName("empty.example.org"))
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    // Feature 084 (ADR 0112): the default language nl renders the Dutch note on purpose (this
    // tenant configures no languages, so the default is nl).
    assertThat(result.getResponse().getContentAsString())
        .contains("Zoeken is niet beschikbaar voor dit domein.")
        .doesNotContain("Search is unavailable");
  }

  @Test
  void unknownTenantHostIs404() throws Exception {
    mockMvc
        .perform(get("/search").param("q", "catalogue").with(serverName("unknown.example.org")))
        .andExpect(status().isNotFound());
  }

  @Test
  void headCarriesTheGetContentLengthAndAnEmptyBody() throws Exception {
    // FR-CN-09 (feature 047): a HEAD on the search endpoint answers the Content-Length of the
    // GET — as an HTML results page and as an RDF hydra:Collection — and an empty body.
    assertHeadCarriesTheGetContentLengthAndAnEmptyBody(
        "/search", "text/html", Map.of("q", "catalogue"));
    assertHeadCarriesTheGetContentLengthAndAnEmptyBody(
        "/search", "text/turtle", Map.of("q", "catalogue"));
  }
}
