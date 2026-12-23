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
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.simple.SimpleRDF;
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
              null);
      return new WebAdapterConfiguration(List.of(example, empty), List.of());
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
}
