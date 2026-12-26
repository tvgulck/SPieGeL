package be.vlaanderen.omgeving.spiegel;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DeploymentInfo;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.CrossDomainExtractSnapshot;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.DatasetDescriptionHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.DatasetStatistics;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.DocumentEndpointHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.EntityTags;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.cache.InMemoryDescriptionCache;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/**
 * ONE process start of the AC-2.5 two-process restart probe (spec 094, ADR 0122 decision 9, as
 * amended). This is <strong>not a test itself</strong>: {@link CrossDomainRestartTest} launches it
 * in its own JVM via {@link ProcessBuilder}, so every start has a fresh {@code VocabularyLabels}
 * static cache, a fresh {@link InMemoryDescriptionCache} and a fresh {@link
 * CrossDomainExtractSnapshot} — faithfully modelling a <strong>process-JVM restart</strong> (the
 * only approved refresh boundary; no same-JVM live reload).
 *
 * <p>Each start wires the tenant through the <strong>real Spring {@link Binder} → {@link
 * ApplicationConfig#webAdapterConfiguration()}</strong> mapping (the same path production uses),
 * then builds the handlers the way {@code EndpointRouteRegistrar} does: ONE {@link
 * CrossDomainExtractSnapshot} per tenant per boot, shared by the document and the
 * dataset-description (VOID) handlers, and a real {@link InMemoryDescriptionCache} bound to the
 * boot id.
 *
 * <p>Scope precision (review turn 3): this probe mirrors the registrar's wiring but does
 * <strong>not</strong> invoke {@code EndpointRouteRegistrar} itself, so it is not registrar-chain
 * proof. The real registrar-chain evidence — real {@code RequestMappingHandlerMapping}, real {@code
 * InMemoryDescriptionCache}, the real {@code EndpointRouteRegistrar#afterSingletonsInstantiated()}
 * and the registered handlers — is {@link EndpointRouteRegistrarChainTest}.
 *
 * <p>Usage: {@code CrossDomainRestartProbe <bootId|RANDOM> <cross|legacy> [oldDocTag oldVoidTag]}.
 * {@code RANDOM} generates a production-like random UUID boot id (as {@code DeploymentInfo} does
 * per process boot); a literal value pins the boot id (the fixed-boot control that isolates the
 * extract bytes from the per-boot random id). {@code cross} configures the explicit cross-domain
 * extract; {@code legacy} configures none (the no-cross-domain control). The extract itself is read
 * from the classpath, where the orchestrator places an isolated directory it rewrites between
 * starts. When the optional old tags of a previous start are given, this start also revalidates
 * with them, so the orchestrator can show a stale tag is answered {@code 200} (not a wrong {@code
 * 304}) while the current tag is answered {@code 304}. Results are printed as {@code KEY=value}
 * lines for the orchestrator to assert on.
 */
public final class CrossDomainRestartProbe {

  private static final String BASE = "https://data.example.org";
  private static final String HOST = "data.example.org";
  private static final String PUBLISHER = "https://data.algemeen.example.org/id/concept/9001";
  private static final String EXTRACT = "cross-domain/refresh-extract.ttl";

  private CrossDomainRestartProbe() {}

  public static void main(String[] args) throws Exception {
    String bootId = args[0].equals("RANDOM") ? UUID.randomUUID().toString() : args[0];
    boolean crossDomain = args[1].equals("cross");

    // Real Spring Binder -> ApplicationConfig mapping (the production configuration path).
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", BASE)
            .withProperty("spiegel.tenants.example.match.host", HOST)
            .withProperty("spiegel.tenants.example.endpoints.doc.kind", "document")
            .withProperty("spiegel.tenants.example.endpoints.doc.path", "/doc/{concept}/{id}")
            .withProperty(
                "spiegel.tenants.example.endpoints.doc.resource", "{base}/id/{concept}/{id}")
            .withProperty("spiegel.tenants.example.title", "Example domain")
            .withProperty("spiegel.tenants.example.publisher", PUBLISHER)
            .withProperty("spiegel.tenants.example.version", "2026.01")
            .withProperty("spiegel.tenants.example.release-date", "2026-01-15");
    if (crossDomain) {
      environment.setProperty(
          "spiegel.tenants.example.label-sources.cross-domain-files[0]", EXTRACT);
    }
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    WebAdapterConfiguration configuration =
        new ApplicationConfig(properties).webAdapterConfiguration();
    TenantConfiguration tenant = configuration.tenants().get(0);

    // One boot: deployment id, one shared snapshot, one real cache, the entity tags.
    DeploymentInfo deployment = new DeploymentInfo(bootId);
    CrossDomainExtractSnapshot snapshot = CrossDomainExtractSnapshot.of(tenant.labelSources());
    InMemoryDescriptionCache cache = new InMemoryDescriptionCache(bootId);
    EntityTags tags = new EntityTags(deployment, tenant, snapshot);

    SpringTemplateEngine engine = engine();
    DocumentEndpointHandler document =
        new DocumentEndpointHandler(
            tenant,
            tenant.endpoints().get(0),
            fixedGraph(),
            cache,
            tags,
            engine,
            noopMetrics(),
            null);
    DatasetDescriptionHandler voidHandler =
        new DatasetDescriptionHandler(tenant, engine, DatasetStatistics.none(), snapshot);

    System.out.println("bootId=" + bootId);
    System.out.println("cacheBootId=" + cache.bootId());
    System.out.println("cacheSizeAtBoot=" + cacheSize(cache));
    System.out.println("crossDomainFiles=" + tenant.labelSources().crossDomainFiles());
    System.out.println("snapshotEmpty=" + snapshot.isEmpty());
    System.out.println("snapshotMaterial=" + snapshot.material());

    // Real document request (Turtle) against the real cache.
    ResponseEntity<?> docTurtle = document.describe(DOC_PATH, docRequest("text/turtle", null));
    String docTag = docTurtle.getHeaders().getETag();
    System.out.println("docStatus=" + docTurtle.getStatusCode().value());
    System.out.println("docTag=" + docTag);
    System.out.println("docRdfSha256=" + sha256((byte[]) docTurtle.getBody()));
    System.out.println("cacheSizeAfterDoc=" + cacheSize(cache));
    ResponseEntity<?> docRevalid = document.describe(DOC_PATH, docRequest("text/turtle", docTag));
    System.out.println("docRevalOwnTagStatus=" + docRevalid.getStatusCode().value());

    // Real VOID requests (Turtle payload and HTML page with the publisher label).
    ResponseEntity<?> voidTurtle = voidHandler.describe(voidRequest("text/turtle", null));
    String voidTag = voidTurtle.getHeaders().getETag();
    System.out.println("voidStatus=" + voidTurtle.getStatusCode().value());
    System.out.println("voidTag=" + voidTag);
    System.out.println("voidRdfSha256=" + sha256((byte[]) voidTurtle.getBody()));
    ResponseEntity<?> voidHtml = voidHandler.describe(voidRequest("text/html", null));
    String voidHtmlBody = new String((byte[]) voidHtml.getBody(), StandardCharsets.UTF_8);
    System.out.println("voidHtmlSha256=" + sha256((byte[]) voidHtml.getBody()));
    System.out.println("voidHtmlHasEen=" + voidHtmlBody.contains("Een"));
    System.out.println("voidHtmlHasTwee=" + voidHtmlBody.contains("Twee"));
    ResponseEntity<?> voidRevalid = voidHandler.describe(voidRequest("text/turtle", voidTag));
    System.out.println("voidRevalOwnTagStatus=" + voidRevalid.getStatusCode().value());

    // Optional cross-start revalidation with the PREVIOUS start's tags (the orchestrator passes
    // them): a stale tag must be answered 200 with the full current body, not a wrong 304.
    if (args.length >= 4 && !args[2].equals("-")) {
      ResponseEntity<?> docStale = document.describe(DOC_PATH, docRequest("text/turtle", args[2]));
      System.out.println("docRevalOldTagStatus=" + docStale.getStatusCode().value());
      System.out.println("docRevalOldTagETag=" + docStale.getHeaders().getETag());
    }
    if (args.length >= 4 && !args[3].equals("-")) {
      ResponseEntity<?> voidStale = voidHandler.describe(voidRequest("text/turtle", args[3]));
      System.out.println("voidRevalOldTagStatus=" + voidStale.getStatusCode().value());
      System.out.println("voidRevalOldTagETag=" + voidStale.getHeaders().getETag());
    }
  }

  private static final Map<String, String> DOC_PATH = Map.of("concept", "organisatie", "id", "42");

  /** A fixed document graph; its content does not affect the tag (derived from the cache key). */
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

  private static SpringTemplateEngine engine() {
    ClassLoaderTemplateResolver resolver =
        new ClassLoaderTemplateResolver(CrossDomainRestartProbe.class.getClassLoader());
    resolver.setPrefix("templates/");
    resolver.setSuffix(".html");
    resolver.setCharacterEncoding("UTF-8");
    SpringTemplateEngine engine = new SpringTemplateEngine();
    engine.setTemplateResolver(resolver);
    return engine;
  }

  private static MetricsRecorder noopMetrics() {
    org.springframework.beans.factory.ObjectProvider<io.micrometer.core.instrument.MeterRegistry>
        provider =
            new org.springframework.beans.factory.ObjectProvider<>() {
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
    return new MetricsRecorder(provider);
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

  private static String sha256(byte[] bytes) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
  }
}
