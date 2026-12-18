package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DeploymentInfo;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebConfig;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ResourceNotFoundHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.net.URI;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Integration tests for description caching, entity tags and {@code 304 Not Modified} (feature 002
 * part 1, ADR 0020): a second identical {@code GET} is served from the {@link DescriptionCache} and
 * the use case runs only once; every {@code 200} description carries a weak {@code ETag} — a short
 * hash of the SPieGeL version, the tenant's configuration version, the boot id, the resource and
 * the variant (media type, profile) — and {@code Cache-Control: public, max-age=0,
 * must-revalidate}; a request whose {@code If-None-Match} matches that tag is answered with {@code
 * 304}, the same tag and no body, without a query and without consulting the cache; a different
 * resource or another media type gets a different tag. The media type is not part of the cache key
 * (ADR 0020, decision 1), so one cached graph serves every format.
 */
@SpringBootTest(
    classes = DescriptionCacheAndETagIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class DescriptionCacheAndETagIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String DOCUMENT_42 = "/doc/organisatie/42";
  private static final String DOCUMENT_43 = "/doc/organisatie/43";
  private static final String CACHE_CONTROL = "public, max-age=0, must-revalidate";

  /** The number of times the stub use case was called. */
  private static final AtomicInteger useCaseCalls = new AtomicInteger();

  /** The in-memory cache the document handler serves from. */
  private static final StubDescriptionCache cache = new StubDescriptionCache();

  @Autowired private MockMvc mockMvc;

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    TenantResolver.class,
    TenantFilter.class,
    EndpointRouteRegistrar.class,
    MetricsRecorder.class,
    ResourceNotFoundHandler.class,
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
                      "{base}/id/{concept}/{id}")));
      return new WebAdapterConfiguration(List.of(example), List.of());
    }

    @Bean
    DeploymentInfo deploymentInfo() {
      return new DeploymentInfo("test-boot");
    }

    @Bean
    DescriptionCache descriptionCache() {
      return cache;
    }

    /** Counting stub that describes local ids {@code 42} and {@code 43} with a small graph. */
    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        useCaseCalls.incrementAndGet();
        if (!"42".equals(spResource.localid()) && !"43".equals(spResource.localid())) {
          throw new ResourceNotFoundException(spResource);
        }
        String resourceUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        graph.add(
            rdf.createIRI(resourceUri),
            rdf.createIRI("http://example.org/p"),
            rdf.createLiteral("value"));
        return graph;
      };
    }
  }

  @BeforeEach
  void resetStubs() {
    useCaseCalls.set(0);
    cache.clear();
  }

  /** Sets the server name of the request, as the servlet container would from the Host header. */
  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
  }

  /** Performs a {@code GET} that must give {@code 200} and returns the response's ETag header. */
  private String getETag(String path, String accept) throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(path).with(serverName("data.example.org")).accept(accept))
            .andExpect(status().isOk())
            .andReturn();
    return result.getResponse().getHeader(HttpHeaders.ETAG);
  }

  @Test
  void servesTheSecondIdenticalGetFromTheCacheWithoutCallingTheUseCaseAgain() throws Exception {
    // ADR 0020: on a cache hit the cached graph is served; the use case runs only on a miss.
    mockMvc
        .perform(get(DOCUMENT_42).with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isOk());
    mockMvc
        .perform(get(DOCUMENT_42).with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString("\"value\"")));
    assertThat(useCaseCalls.get()).isEqualTo(1);
    assertThat(cache.size()).isEqualTo(1);
  }

  @Test
  void every200DescriptionCarriesAWeakETagAndCacheControl() throws Exception {
    // ADR 0020, decisions 4 and 5: the tag is weak, a short hash of the key, versions and variant.
    MvcResult result =
        mockMvc
            .perform(get(DOCUMENT_42).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL))
            .andReturn();
    String etag = result.getResponse().getHeader(HttpHeaders.ETAG);
    assertThat(etag).isNotNull().matches("W/\"[0-9a-f]{16}\"");
  }

  @Test
  void ifNoneMatchMatchingTheETagGives304WithTheSameETagAndAnEmptyBody() throws Exception {
    // NFR-OPS-03: a matching If-None-Match is answered with 304, the same tag, no body.
    String etag = getETag(DOCUMENT_42, "text/turtle");
    assertThat(useCaseCalls.get()).isEqualTo(1);
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT_42)
                    .with(serverName("data.example.org"))
                    .accept("text/turtle")
                    .header(HttpHeaders.IF_NONE_MATCH, etag))
            .andExpect(status().isNotModified())
            .andExpect(header().string(HttpHeaders.ETAG, etag))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL))
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).isEmpty();
    assertThat(useCaseCalls.get()).isEqualTo(1);
  }

  @Test
  void a304NeedsNoQueryEvenWhenTheCacheIsEmpty() throws Exception {
    // ADR 0020: the 304 is computed from the versions and the negotiated variant alone, so it needs
    // no query and no serialisation — even with an empty cache.
    String etag = getETag(DOCUMENT_42, "text/turtle");
    cache.clear();
    mockMvc
        .perform(
            get(DOCUMENT_42)
                .with(serverName("data.example.org"))
                .accept("text/turtle")
                .header(HttpHeaders.IF_NONE_MATCH, etag))
        .andExpect(status().isNotModified())
        .andExpect(header().string(HttpHeaders.ETAG, etag));
    assertThat(useCaseCalls.get()).isEqualTo(1);
    assertThat(cache.size()).isZero();
  }

  @Test
  void aNonMatchingIfNoneMatchGivesTheFull200Description() throws Exception {
    String etag = getETag(DOCUMENT_42, "text/turtle");
    mockMvc
        .perform(
            get(DOCUMENT_42)
                .with(serverName("data.example.org"))
                .accept("text/turtle")
                .header(HttpHeaders.IF_NONE_MATCH, "W/\"0000000000000000\""))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.ETAG, etag))
        .andExpect(content().contentTypeCompatibleWith("text/turtle"));
  }

  @Test
  void differentResourcesGetDifferentETags() throws Exception {
    // The resource is part of the tag through the cache key, so another resource, another tag.
    String etag42 = getETag(DOCUMENT_42, "text/turtle");
    String etag43 = getETag(DOCUMENT_43, "text/turtle");
    assertThat(etag42).isNotEqualTo(etag43);
    assertThat(useCaseCalls.get()).isEqualTo(2);
  }

  @Test
  void theETagChangesWithTheMediaTypeButNotTheCacheEntry() throws Exception {
    // ADR 0020, decision 4: the variant (media type) is part of the tag, but not of the cache key
    // (decision 1), so the second format is served from the same cached graph.
    MvcResult turtle =
        mockMvc
            .perform(
                get(DOCUMENT_42 + ".ttl")
                    .with(serverName("data.example.org"))
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    MvcResult jsonLd =
        mockMvc
            .perform(
                get(DOCUMENT_42 + ".jsonld")
                    .with(serverName("data.example.org"))
                    .accept("application/ld+json"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/ld+json"))
            .andReturn();
    String turtleTag = turtle.getResponse().getHeader(HttpHeaders.ETAG);
    String jsonLdTag = jsonLd.getResponse().getHeader(HttpHeaders.ETAG);
    assertThat(turtleTag).isNotNull().matches("W/\"[0-9a-f]{16}\"");
    assertThat(jsonLdTag).isNotNull().isNotEqualTo(turtleTag);
    assertThat(useCaseCalls.get()).isEqualTo(1);
    assertThat(cache.size()).isEqualTo(1);
  }
}
