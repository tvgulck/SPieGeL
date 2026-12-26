package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DeploymentInfo;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.DatasetDescriptionHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.DocumentEndpointHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.EndpointRouteRegistrar;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.cache.InMemoryDescriptionCache;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.Supplier;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/**
 * AC-2.5 REAL registrar-chain evidence (spec 094, ADR 0122 decision 9): the configuration-version /
 * cache / ETag follow-through wired through the <strong>real {@link
 * EndpointRouteRegistrar}</strong>, not through handlers constructed by the test.
 *
 * <p>This complements the two-process refresh evidence of {@link CrossDomainRestartTest}. That
 * probe deliberately builds its handlers itself (mirroring the registrar) to isolate the refresh
 * across process JVMs; it is <strong>not</strong> registrar-chain proof. This test is the
 * registrar-chain proof: it builds the tenant through the <strong>real Spring {@link Binder} →
 * {@link ApplicationConfig#webAdapterConfiguration()}</strong> mapping, hands a <strong>real {@link
 * RequestMappingHandlerMapping}</strong> and a <strong>real {@link
 * InMemoryDescriptionCache}</strong> to the <strong>real {@link EndpointRouteRegistrar}</strong>,
 * calls the real {@link EndpointRouteRegistrar#afterSingletonsInstantiated()}, and then invokes the
 * <strong>registered</strong> document and dataset-description (VOID) handlers obtained from the
 * handler mapping — handlers the registrar constructed and wired, which this test never builds
 * itself.
 *
 * <p>Only unrelated collaborators are stubbed: the {@link GetResourceUseCase} (a fixed graph), the
 * {@link MetricsRecorder}, and the data-source / search-port / cross-source / meter-registry
 * providers (empty). The document and VOID handlers, their {@code EntityTags} and their shared
 * {@code CrossDomainExtractSnapshot} are all produced by the registrar.
 *
 * <p>Scope precision: a single JVM cannot show a same-path <em>refresh</em> of the label, because
 * {@code VocabularyLabels} keeps a static label cache — that refresh (Een→Twee at one path) is what
 * {@link CrossDomainRestartTest} proves across two process JVMs. This test proves the registrar
 * wiring: the registered handlers serve entity tags that move with the explicit cross-domain
 * component, render the cross-domain HTML label, and use the real per-boot cache.
 */
class EndpointRouteRegistrarChainTest {

  private static final String BASE = "https://data.example.org";
  private static final String HOST = "data.example.org";
  private static final String PUBLISHER = "https://data.algemeen.example.org/id/concept/9001";
  private static final String CROSS_EXTRACT = "cross-domain/ac25-extract.ttl";
  private static final String BOOT = "registrar-chain-boot";
  private static final Map<String, String> DOC_PATH = Map.of("concept", "organisatie", "id", "42");

  /** One real registrar chain: the handler mapping, the real cache and the mapped tenant. */
  private record Chain(
      RequestMappingHandlerMapping handlerMapping,
      InMemoryDescriptionCache cache,
      TenantConfiguration tenant) {}

  /**
   * Builds a real registrar chain for the given Binder environment and runs the real {@link
   * EndpointRouteRegistrar#afterSingletonsInstantiated()}. The document and VOID handlers are
   * constructed and registered by the registrar, not by this test.
   */
  private static Chain buildChain(MockEnvironment environment) {
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    WebAdapterConfiguration configuration =
        new ApplicationConfig(properties).webAdapterConfiguration();
    TenantConfiguration tenant = configuration.tenants().get(0);

    RequestMappingHandlerMapping handlerMapping = new RequestMappingHandlerMapping();
    InMemoryDescriptionCache cache = new InMemoryDescriptionCache(BOOT);
    DeploymentInfo deployment = new DeploymentInfo(BOOT);

    EndpointRouteRegistrar registrar =
        new EndpointRouteRegistrar(
            handlerMapping,
            configuration,
            templateEngine(),
            fixedGraph(),
            cache,
            deployment,
            noopMetrics(),
            emptyProvider(),
            emptyProvider(),
            emptyProvider(),
            nullMeterRegistryProvider());
    registrar.afterSingletonsInstantiated();
    return new Chain(handlerMapping, cache, tenant);
  }

  private static MockEnvironment baseEnvironment() {
    return new MockEnvironment()
        .withProperty("spiegel.tenants.example.base", BASE)
        .withProperty("spiegel.tenants.example.match.host", HOST)
        .withProperty("spiegel.tenants.example.endpoints.doc.kind", "document")
        .withProperty("spiegel.tenants.example.endpoints.doc.path", "/doc/{concept}/{id}")
        .withProperty("spiegel.tenants.example.endpoints.doc.resource", "{base}/id/{concept}/{id}")
        .withProperty("spiegel.tenants.example.title", "Example domain")
        .withProperty("spiegel.tenants.example.publisher", PUBLISHER)
        .withProperty("spiegel.tenants.example.version", "2026.01")
        .withProperty("spiegel.tenants.example.release-date", "2026-01-15");
  }

  private static MockEnvironment crossDomainEnvironment() {
    return baseEnvironment()
        .withProperty("spiegel.tenants.example.label-sources.cross-domain-files[0]", CROSS_EXTRACT);
  }

  /** The handler the registrar registered for the given handler type, or {@code null}. */
  private static <T> T registeredHandler(RequestMappingHandlerMapping mapping, Class<T> type) {
    for (var handlerMethod : mapping.getHandlerMethods().values()) {
      if (type.isInstance(handlerMethod.getBean())) {
        return type.cast(handlerMethod.getBean());
      }
    }
    return null;
  }

  @Test
  void registrarRegistersTheDocumentAndVoidRoutes() {
    Chain chain = buildChain(crossDomainEnvironment());

    // The real registrar constructed and registered both handlers into the real handler mapping.
    assertThat(registeredHandler(chain.handlerMapping(), DocumentEndpointHandler.class))
        .isNotNull();
    assertThat(registeredHandler(chain.handlerMapping(), DatasetDescriptionHandler.class))
        .isNotNull();
    // The Binder mapped the explicit cross-domain component into the tenant the registrar used.
    assertThat(chain.tenant().labelSources().crossDomainFiles()).containsExactly(CROSS_EXTRACT);
  }

  @Test
  void registeredDocumentHandlerServesATagAndUsesTheRealCache() {
    Chain chain = buildChain(crossDomainEnvironment());
    DocumentEndpointHandler document =
        registeredHandler(chain.handlerMapping(), DocumentEndpointHandler.class);
    assertThat(document).isNotNull();
    assertThat(cacheSize(chain.cache())).isEqualTo(0);

    ResponseEntity<?> response = document.describe(DOC_PATH, docRequest("text/turtle", null));

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(response.getHeaders().getETag()).isNotBlank();
    // The registrar wired the REAL InMemoryDescriptionCache into the document handler.
    assertThat(cacheSize(chain.cache())).isEqualTo(1);
    assertThat(chain.cache().bootId()).isEqualTo(BOOT);
  }

  @Test
  void registeredVoidHandlerServesATagAndTheCrossDomainHtmlLabel() {
    Chain chain = buildChain(crossDomainEnvironment());
    DatasetDescriptionHandler voidHandler =
        registeredHandler(chain.handlerMapping(), DatasetDescriptionHandler.class);
    assertThat(voidHandler).isNotNull();

    ResponseEntity<?> response = voidHandler.describe(voidRequest("text/html", null));
    String body = new String((byte[]) response.getBody(), StandardCharsets.UTF_8);

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(response.getHeaders().getETag()).isNotBlank();
    // The registrar-wired VOID handler renders the cross-domain label of the dataset publisher.
    assertThat(body).contains("Een");
  }

  @Test
  void registeredDocumentHandlerRendersTheCrossDomainLabel() {
    Chain chain = buildChain(crossDomainEnvironment());
    DocumentEndpointHandler document =
        registeredHandler(chain.handlerMapping(), DocumentEndpointHandler.class);
    assertThat(document).isNotNull();

    ResponseEntity<?> response = document.describe(DOC_PATH, docRequest("text/html", null));
    String body = new String((byte[]) response.getBody(), StandardCharsets.UTF_8);

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    // The document graph links the cross-domain publisher IRI; the registrar-wired handler renders
    // its cross-domain extract label as the link text.
    assertThat(body).contains("Een");
  }

  @Test
  void registrarWiredTagsMoveWithTheCrossDomainComponent() {
    Chain crossDomain = buildChain(crossDomainEnvironment());
    Chain legacy = buildChain(baseEnvironment()); // same config, no cross-domain component

    DocumentEndpointHandler crossDoc =
        registeredHandler(crossDomain.handlerMapping(), DocumentEndpointHandler.class);
    DocumentEndpointHandler legacyDoc =
        registeredHandler(legacy.handlerMapping(), DocumentEndpointHandler.class);
    DatasetDescriptionHandler crossVoid =
        registeredHandler(crossDomain.handlerMapping(), DatasetDescriptionHandler.class);
    DatasetDescriptionHandler legacyVoid =
        registeredHandler(legacy.handlerMapping(), DatasetDescriptionHandler.class);

    String crossDocTag =
        crossDoc.describe(DOC_PATH, docRequest("text/turtle", null)).getHeaders().getETag();
    String legacyDocTag =
        legacyDoc.describe(DOC_PATH, docRequest("text/turtle", null)).getHeaders().getETag();
    String crossVoidTag =
        crossVoid.describe(voidRequest("text/turtle", null)).getHeaders().getETag();
    String legacyVoidTag =
        legacyVoid.describe(voidRequest("text/turtle", null)).getHeaders().getETag();

    // Through the REAL registrar chain, the explicit cross-domain component moves both tags.
    assertThat(crossDocTag).isNotEqualTo(legacyDocTag);
    assertThat(crossVoidTag).isNotEqualTo(legacyVoidTag);

    // …and the cross-domain HTML label is absent without the component (it comes from the extract).
    String legacyVoidBody =
        new String(
            (byte[]) legacyVoid.describe(voidRequest("text/html", null)).getBody(),
            StandardCharsets.UTF_8);
    assertThat(legacyVoidBody).doesNotContain("Een");
  }

  // ----- unrelated collaborators (stubbed) and request/template helpers -----

  private static GetResourceUseCase fixedGraph() {
    return (userContext, spResource, profile) -> {
      SimpleRDF rdf = new SimpleRDF();
      Graph graph = rdf.createGraph();
      String uri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
      graph.add(
          rdf.createIRI(uri),
          rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label"),
          rdf.createLiteral("Organisatie 42", "nl"));
      graph.add(
          rdf.createIRI(uri),
          rdf.createIRI("http://example.org/related"),
          rdf.createIRI(PUBLISHER));
      return graph;
    };
  }

  private static SpringTemplateEngine templateEngine() {
    ClassLoaderTemplateResolver resolver =
        new ClassLoaderTemplateResolver(EndpointRouteRegistrarChainTest.class.getClassLoader());
    resolver.setPrefix("templates/");
    resolver.setSuffix(".html");
    resolver.setCharacterEncoding("UTF-8");
    SpringTemplateEngine engine = new SpringTemplateEngine();
    engine.setTemplateResolver(resolver);
    return engine;
  }

  private static MetricsRecorder noopMetrics() {
    return new MetricsRecorder(nullMeterRegistryProvider());
  }

  /** An empty provider for the data-source / search-port / cross-source maps. */
  private static <T> ObjectProvider<T> emptyProvider() {
    return new ObjectProvider<>() {
      @Override
      public T getObject() {
        return null;
      }

      @Override
      public T getObject(Object... args) {
        return null;
      }

      @Override
      public T getIfAvailable() {
        return null;
      }

      @Override
      public T getIfUnique() {
        return null;
      }

      @Override
      public T getIfAvailable(Supplier<T> defaultSupplier) {
        return defaultSupplier.get();
      }

      @Override
      public java.util.Iterator<T> iterator() {
        return java.util.Collections.emptyIterator();
      }
    };
  }

  private static ObjectProvider<io.micrometer.core.instrument.MeterRegistry>
      nullMeterRegistryProvider() {
    return new ObjectProvider<>() {
      @Override
      public io.micrometer.core.instrument.MeterRegistry getObject() {
        return null;
      }

      @Override
      public io.micrometer.core.instrument.MeterRegistry getObject(Object... args) {
        return null;
      }

      @Override
      public io.micrometer.core.instrument.MeterRegistry getIfAvailable() {
        return null;
      }

      @Override
      public io.micrometer.core.instrument.MeterRegistry getIfUnique() {
        return null;
      }

      @Override
      public java.util.Iterator<io.micrometer.core.instrument.MeterRegistry> iterator() {
        return java.util.Collections.emptyIterator();
      }
    };
  }

  private static MockHttpServletRequest docRequest(String accept, String ifNoneMatch) {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/doc/organisatie/42");
    request.addHeader(HttpHeaders.ACCEPT, accept);
    if (ifNoneMatch != null) {
      request.addHeader(HttpHeaders.IF_NONE_MATCH, ifNoneMatch);
    }
    request.setServerName(HOST);
    request.setScheme("https");
    request.setServerPort(443);
    return request;
  }

  private static MockHttpServletRequest voidRequest(String accept, String ifNoneMatch) {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/.well-known/void");
    request.addHeader(HttpHeaders.ACCEPT, accept);
    if (ifNoneMatch != null) {
      request.addHeader(HttpHeaders.IF_NONE_MATCH, ifNoneMatch);
    }
    request.setServerName(HOST);
    request.setScheme("https");
    request.setServerPort(443);
    return request;
  }

  /** The number of cached descriptions, read reflectively (the cache exposes no public size). */
  private static int cacheSize(InMemoryDescriptionCache cache) {
    try {
      Field field = InMemoryDescriptionCache.class.getDeclaredField("descriptions");
      field.setAccessible(true);
      return ((Map<?, ?>) field.get(cache)).size();
    } catch (ReflectiveOperationException exception) {
      return -1;
    }
  }
}
