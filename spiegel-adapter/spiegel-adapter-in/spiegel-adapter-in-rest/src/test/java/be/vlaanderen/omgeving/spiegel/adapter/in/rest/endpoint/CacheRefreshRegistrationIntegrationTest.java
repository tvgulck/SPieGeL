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
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ResourceNotFoundHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Feature 048 (NFR-PERF-02, ADR 0075): the document handler registers, with every description it
 * stores, the reloader that fetches that description again — the same resource, profile and user
 * context — so a cache with background refresh can reload the entry before it expires. A cache
 * without background refresh ignores the reloader (the port's default put), which is what every
 * other integration test exercises.
 */
@SpringBootTest(
    classes = CacheRefreshRegistrationIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class CacheRefreshRegistrationIntegrationTest {

  private static final String BASE = "https://data.example.org";

  /** The number of times the stub use case was called. */
  private static final AtomicInteger useCaseCalls = new AtomicInteger();

  /** The cache that records the reloaders the handler registers. */
  private static final RecordingDescriptionCache cache = new RecordingDescriptionCache();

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

  @Test
  void registersAReloaderWithEveryStoredDescription() throws Exception {
    mockMvc
        .perform(get("/doc/organisatie/42").with(serverName("data.example.org")))
        .andExpect(status().isOk());
    assertThat(useCaseCalls.get()).isEqualTo(1);

    // One reloader was registered, for the description's own cache key.
    assertThat(cache.reloaders).hasSize(1);
    Map.Entry<DescriptionCache.CacheKey, Supplier<Graph>> registered =
        cache.reloaders.entrySet().iterator().next();
    assertThat(registered.getKey().tenantId()).isEqualTo("example");
    assertThat(registered.getKey().localid()).isEqualTo("42");
    assertThat(registered.getKey().profile()).isEqualTo("default");
    assertThat(registered.getKey().accessLevel()).isEqualTo("public");

    // The reloader fetches the same description again through the use case.
    Graph reloaded = registered.getValue().get();
    assertThat(useCaseCalls.get()).isEqualTo(2);
    assertThat(reloaded.size()).isEqualTo(1);
  }

  @Test
  void servesASecondRequestFromTheCacheWithoutReregistering() throws Exception {
    mockMvc
        .perform(get("/doc/organisatie/42").with(serverName("data.example.org")))
        .andExpect(status().isOk());
    mockMvc
        .perform(get("/doc/organisatie/42").with(serverName("data.example.org")))
        .andExpect(status().isOk());

    assertThat(useCaseCalls.get()).isEqualTo(1);
    assertThat(cache.reloaders).hasSize(1);
  }

  /**
   * A {@link StubDescriptionCache} that also records the reloader of every {@link
   * DescriptionCache#put(DescriptionCache.CacheKey, Graph, Supplier)} call.
   */
  private static final class RecordingDescriptionCache extends StubDescriptionCache {

    private final Map<DescriptionCache.CacheKey, Supplier<Graph>> reloaders =
        new ConcurrentHashMap<>();

    @Override
    public void put(DescriptionCache.CacheKey key, Graph description, Supplier<Graph> reloader) {
      super.put(key, description);
      reloaders.put(key, reloader);
    }

    @Override
    public void clear() {
      super.clear();
      reloaders.clear();
    }
  }
}
