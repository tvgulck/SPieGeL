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
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.SearchHit;
import be.vlaanderen.omgeving.spiegel.application.port.out.SearchPort;
import be.vlaanderen.omgeving.spiegel.application.service.CrossSourceSearchService;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Feature 054 (FR-SRCH-02, ADR 0082): a {@code search} endpoint whose tenant names several data
 * sources in its search settings queries all of them in one request through their own {@link
 * SearchPort} and merges the hits — deduplicated by resource IRI, in source order, bounded by the
 * tenant's merged maximum. A source that fails is skipped and reported to the failure listener
 * (metered and logged by the wiring) instead of failing the whole request; the search fails only
 * when every source failed. A tenant that names no sources keeps the single-source behaviour of
 * feature 035 exactly. The fan-out lives in the application service {@link
 * CrossSourceSearchService}, not in the web handler; these tests stub the sources.
 */
@SpringBootTest(
    classes = CrossSourceSearchIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class CrossSourceSearchIntegrationTest {

  private static final String BASE = "https://data.example.org";

  /** The sources that were reported to the failure listener (the metering seam), per test. */
  private static final List<String> REPORTED_FAILURES = new CopyOnWriteArrayList<>();

  /** The number of searches the single-source stub port has run. */
  private static final AtomicInteger SINGLE_CALLS = new AtomicInteger();

  @Autowired private MockMvc mockMvc;

  private static void recordFailure(String sourceName, RuntimeException failure) {
    REPORTED_FAILURES.add(sourceName);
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
      TenantConfiguration cross =
          new TenantConfiguration(
              "cross",
              URI.create("https://cross.example.org"),
              "cross.example.org",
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
              new TenantConfiguration.SearchSettings(null, 50, List.of("sourceA", "sourceB"), 10),
              null,
              null,
              null,
              null,
              null);
      TenantConfiguration bounded =
          new TenantConfiguration(
              "bounded",
              URI.create("https://bounded.example.org"),
              "bounded.example.org",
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
              new TenantConfiguration.SearchSettings(null, 50, List.of("sourceA", "sourceB"), 2),
              null,
              null,
              null,
              null,
              null);
      TenantConfiguration single =
          new TenantConfiguration(
              "single",
              URI.create("https://single.example.org"),
              "single.example.org",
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
      return new WebAdapterConfiguration(List.of(cross, bounded, single), List.of());
    }

    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      QueryPort port =
          (userContext, query, timeout, maxResults) -> {
            throw new UnsupportedOperationException("the stub search ports are used, not this one");
          };
      return Map.of("store", new DataSourceBinding(port, Duration.ofSeconds(10), 1000));
    }

    @Bean
    Map<String, SearchPort> searchPorts() {
      SearchPort single =
          (userContext, keyword, timeout, maxResults) -> {
            SINGLE_CALLS.incrementAndGet();
            return List.of(new SearchHit(BASE + "/id/single/1", "Single hit"));
          };
      return Map.of("single:/search", single);
    }

    @Bean
    Map<String, CrossSourceSearchService> crossSourceSearchServices() {
      SearchPort sourceA =
          (userContext, keyword, timeout, maxResults) -> {
            if (keyword.contains("allbroken")) {
              throw new SourceException("source A exploded", new RuntimeException());
            }
            if (keyword.contains("broken")) {
              return List.of(new SearchHit(BASE + "/id/catalogus/1", "Catalogue one"));
            }
            if (keyword.contains("bound")) {
              return List.of(new SearchHit(BASE + "/id/bound/1", "Bound one"));
            }
            if (keyword.contains("catalogue")) {
              return List.of(
                  new SearchHit(BASE + "/id/catalogus/1", "Catalogue one"),
                  new SearchHit(BASE + "/id/catalogus/2", "Catalogue two"));
            }
            return List.of();
          };
      SearchPort sourceB =
          (userContext, keyword, timeout, maxResults) -> {
            if (keyword.contains("allbroken") || keyword.contains("broken")) {
              throw new SourceException("source B exploded", new RuntimeException());
            }
            if (keyword.contains("bound")) {
              return List.of(
                  new SearchHit(BASE + "/id/bound/2", "Bound two"),
                  new SearchHit(BASE + "/id/bound/3", "Bound three"),
                  new SearchHit(BASE + "/id/bound/4", "Bound four"));
            }
            if (keyword.contains("catalogue")) {
              return List.of(
                  new SearchHit(BASE + "/id/catalogus/2", "Catalogue two B"),
                  new SearchHit(BASE + "/id/catalogus/3", "Catalogue three"));
            }
            return List.of();
          };
      List<CrossSourceSearchService.Source> sources =
          List.of(
              new CrossSourceSearchService.Source("sourceA", sourceA, Duration.ofSeconds(3), 50),
              new CrossSourceSearchService.Source("sourceB", sourceB, Duration.ofSeconds(3), 50));
      return Map.of(
          "cross:/search",
          new CrossSourceSearchService(
              sources, 10, CrossSourceSearchIntegrationTest::recordFailure),
          "bounded:/search",
          new CrossSourceSearchService(
              sources, 2, CrossSourceSearchIntegrationTest::recordFailure));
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

  private static int occurrences(String text, String token) {
    int count = 0;
    for (int at = text.indexOf(token); at >= 0; at = text.indexOf(token, at + 1)) {
      count++;
    }
    return count;
  }

  @Test
  void resultsOfTwoSourcesAreMergedAndDeduplicatedByIri() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/search")
                    .param("q", "catalogue")
                    .with(serverName("cross.example.org"))
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // Both sources contribute, in source order.
    assertThat(body)
        .contains("href=\"" + BASE + "/id/catalogus/1\"")
        .contains("href=\"" + BASE + "/id/catalogus/2\"")
        .contains("href=\"" + BASE + "/id/catalogus/3\"")
        .contains("Catalogue one")
        .contains("Catalogue three");
    // The shared IRI appears once, with the first source's label.
    assertThat(occurrences(body, "href=\"" + BASE + "/id/catalogus/2\"")).isEqualTo(1);
    assertThat(body).contains("Catalogue two").doesNotContain("Catalogue two B");
  }

  @Test
  void crossSourceSearchAsRdfIsOneMergedHydraCollection() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/search")
                    .param("q", "catalogue")
                    .with(serverName("cross.example.org"))
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("http://www.w3.org/ns/hydra/core#Collection");
    // One merged collection whose totalItems counts the three deduplicated hits of both sources.
    assertThat(body)
        .contains("http://www.w3.org/ns/hydra/core#totalItems")
        .contains("\"3\"^^<http://www.w3.org/2001/XMLSchema#long>")
        .contains(BASE + "/id/catalogus/1")
        .contains(BASE + "/id/catalogus/2")
        .contains(BASE + "/id/catalogus/3");
  }

  @Test
  void aFailingSourceIsSkippedAndReportedInsteadOfBreakingTheResponse() throws Exception {
    REPORTED_FAILURES.clear();
    MvcResult result =
        mockMvc
            .perform(
                get("/search")
                    .param("q", "broken")
                    .with(serverName("cross.example.org"))
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // Source A still answers; source B failed and was skipped, not fatal. Feature 084 (ADR 0112):
    // the note is absent in both the Dutch and the English word, so the negative pin cannot pass
    // vacuously now that the default language renders Dutch.
    assertThat(body)
        .contains("href=\"" + BASE + "/id/catalogus/1\"")
        .doesNotContain("De zoekopdracht kon niet worden voltooid.")
        .doesNotContain("Search could not be completed");
    assertThat(REPORTED_FAILURES).containsExactly("sourceB");
  }

  @Test
  void theSearchFailsOnlyWhenEverySourceFailed() throws Exception {
    REPORTED_FAILURES.clear();
    MvcResult result =
        mockMvc
            .perform(
                get("/search")
                    .param("q", "allbroken")
                    .with(serverName("cross.example.org"))
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    // Feature 084 (ADR 0112): the default language nl renders the Dutch note on purpose.
    assertThat(result.getResponse().getContentAsString())
        .contains("De zoekopdracht kon niet worden voltooid.")
        .doesNotContain("Search could not be completed");
    assertThat(REPORTED_FAILURES).containsExactly("sourceA", "sourceB");
  }

  @Test
  void theMergedBoundIsRespectedAcrossSources() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/search")
                    .param("q", "bound")
                    .with(serverName("bounded.example.org"))
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // The merged maximum is 2: source A's hit plus the first hit of source B, nothing more.
    assertThat(body)
        .contains("href=\"" + BASE + "/id/bound/1\"")
        .contains("href=\"" + BASE + "/id/bound/2\"")
        .doesNotContain("/id/bound/3")
        .doesNotContain("/id/bound/4");
    assertThat(occurrences(body, "href=\"" + BASE + "/id/bound/")).isEqualTo(2);
  }

  @Test
  void withoutSourcesTheSingleSourceBehaviourIsUnchanged() throws Exception {
    int before = SINGLE_CALLS.get();
    MvcResult result =
        mockMvc
            .perform(
                get("/search")
                    .param("q", "catalogue")
                    .with(serverName("single.example.org"))
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // The tenant names no sources: only its own data source's port runs, as in feature 035.
    assertThat(body)
        .contains("href=\"" + BASE + "/id/single/1\"")
        .contains("Single hit")
        .doesNotContain("/id/catalogus/");
    assertThat(SINGLE_CALLS.get() - before).isEqualTo(1);
  }
}
