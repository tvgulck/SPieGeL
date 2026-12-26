package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import java.net.URI;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/**
 * AC-3.1 legacy preservation, pinned to <strong>pristine-HEAD known answers</strong> (spec 094,
 * AC-2.5; ADR 0122, decision 9, as amended). A tenant with <strong>no cross-domain
 * extracts</strong> must keep its exact legacy configuration version, entity tags and page payloads
 * byte for byte.
 *
 * <p>The expected values below were captured on <strong>pristine HEAD</strong> (git archive of
 * {@code 251497f}, before this change) at the fixed boot id {@link #BOOT} with the fixed legacy
 * tenant of {@link #legacyTenant()}, and the <strong>identical probe run on the patched code
 * reproduced every value byte for byte at the same boot id</strong> — a patched-vs-pristine
 * comparison at one boot id, not two patched starts. The boots are fixed here precisely to isolate
 * the configuration/extract bytes from the per-boot random {@code bootId} (production {@code
 * DeploymentInfo} is a random UUID per process boot, and {@link EntityTags#weakTag} already
 * includes it, so two real restarts never share a tag even without this change).
 *
 * <p>These are real {@link DocumentEndpointHandler} and {@link DatasetDescriptionHandler} requests,
 * not {@link EntityTags#matches} self-comparisons. The cache is the module's {@link
 * StubDescriptionCache} double; the real {@code InMemoryDescriptionCache} is exercised in the
 * bootstrap two-process restart test.
 */
class LegacyByteCompatibilityTest {

  /**
   * The fixed boot id of the pristine-HEAD capture; held constant to isolate configuration bytes.
   */
  private static final String BOOT = "known-answer-boot";

  private static final String DCT = "http://purl.org/dc/terms/";

  // Pristine-HEAD known answers, captured at BOOT for legacyTenant() (see class javadoc).
  private static final String PRISTINE_CONFIG_VERSION = "0e2cdab1b1b503ec";
  private static final String PRISTINE_DOC_TAG_TURTLE = "W/\"1f8280bc37bb5ddd\"";
  private static final String PRISTINE_DOC_RDF_SHA256 =
      "5f49367d6081c84445ba15064b87c47cc2a4a661ebfd932b3e5692928eca7699";
  private static final String PRISTINE_DOC_TAG_HTML = "W/\"d0d38e26e7e02e10\"";
  private static final String PRISTINE_DOC_HTML_SHA256 =
      "84ad9fa9dcb37cc5674e46bd52f7ca22b005d00c57e6c3ca7b304ee630ca9eb0";
  private static final String PRISTINE_VOID_TAG = "W/\"8e49206c1dcee2510998508122eaed8ead2d6c0b\"";
  private static final String PRISTINE_VOID_RDF_SHA256 =
      "f8044fb25ccbd0d6409a5c78737155a37b45dfbf0b4f5f667c12111b97cb07d1";
  private static final String PRISTINE_VOID_HTML_SHA256 =
      "f081535b6407a206701a05eabae8a45ecb2c7898a190157279dd3d78065aad71";

  /** The fixed LEGACY tenant of the pristine capture: vocabulary-only, no cross-domain extracts. */
  private static TenantConfiguration legacyTenant() {
    return new TenantConfiguration(
        "example",
        URI.create("https://data.example.org"),
        "data.example.org",
        null,
        List.of(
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
        Map.of("dct", DCT),
        new TenantConfiguration.DatasetMetadata(
            "Example domain",
            null,
            URI.create(DCT + "title"),
            null,
            "2026.01",
            LocalDate.of(2026, 1, 15),
            null,
            null),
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
        // Legacy one-arg form: vocabulary extracts only, no cross-domain component.
        new TenantConfiguration.LabelSources(List.of("vocabularies/test-vocabulary.ttl")),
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

  /** The fixed document graph of the pristine capture (drives the document payload pins). */
  private static GetResourceUseCase captureUseCase() {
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
          rdf.createIRI(DCT + "title"));
      return graph;
    };
  }

  private static SpringTemplateEngine engine() {
    ClassLoaderTemplateResolver resolver =
        new ClassLoaderTemplateResolver(LegacyByteCompatibilityTest.class.getClassLoader());
    resolver.setPrefix("templates/");
    resolver.setSuffix(".html");
    resolver.setCharacterEncoding("UTF-8");
    SpringTemplateEngine engine = new SpringTemplateEngine();
    engine.setTemplateResolver(resolver);
    return engine;
  }

  private static MetricsRecorder noopMetrics() {
    ObjectProvider<io.micrometer.core.instrument.MeterRegistry> provider =
        new ObjectProvider<>() {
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
    request.setServerName("data.example.org");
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
    request.setServerName("data.example.org");
    request.setScheme("https");
    request.setServerPort(443);
    return request;
  }

  private static String sha256(byte[] bytes) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
  }

  @Test
  void legacyTenantReproducesEveryPristineHeadKnownAnswerByteForByte() throws Exception {
    TenantConfiguration tenant = legacyTenant();
    // The patched API: the snapshot of a vocabulary-only tenant is EMPTY, so the legacy digest
    // branches are taken and the pristine values are reproduced.
    CrossDomainExtractSnapshot snapshot = CrossDomainExtractSnapshot.of(tenant.labelSources());
    assertThat(snapshot.isEmpty()).isTrue();

    assertThat(EntityTags.configurationVersion(tenant, snapshot))
        .isEqualTo(PRISTINE_CONFIG_VERSION);

    SpringTemplateEngine engine = engine();
    EntityTags tags = new EntityTags(BOOT, tenant, snapshot);
    DocumentEndpointHandler document =
        new DocumentEndpointHandler(
            tenant,
            tenant.endpoints().get(0),
            captureUseCase(),
            new StubDescriptionCache(),
            tags,
            engine,
            noopMetrics(),
            null);

    ResponseEntity<?> docTurtle =
        document.describe(
            Map.of("concept", "organisatie", "id", "42"), docRequest("text/turtle", null));
    assertThat(docTurtle.getStatusCode().value()).isEqualTo(200);
    assertThat(docTurtle.getHeaders().getETag()).isEqualTo(PRISTINE_DOC_TAG_TURTLE);
    assertThat(sha256((byte[]) docTurtle.getBody())).isEqualTo(PRISTINE_DOC_RDF_SHA256);

    ResponseEntity<?> docHtml =
        document.describe(
            Map.of("concept", "organisatie", "id", "42"), docRequest("text/html", null));
    assertThat(docHtml.getStatusCode().value()).isEqualTo(200);
    assertThat(docHtml.getHeaders().getETag()).isEqualTo(PRISTINE_DOC_TAG_HTML);
    assertThat(sha256((byte[]) docHtml.getBody())).isEqualTo(PRISTINE_DOC_HTML_SHA256);

    DatasetDescriptionHandler voidHandler = new DatasetDescriptionHandler(tenant, engine);
    ResponseEntity<?> voidTurtle = voidHandler.describe(voidRequest("text/turtle", null));
    assertThat(voidTurtle.getStatusCode().value()).isEqualTo(200);
    assertThat(voidTurtle.getHeaders().getETag()).isEqualTo(PRISTINE_VOID_TAG);
    assertThat(sha256((byte[]) voidTurtle.getBody())).isEqualTo(PRISTINE_VOID_RDF_SHA256);

    ResponseEntity<?> voidHtml = voidHandler.describe(voidRequest("text/html", null));
    assertThat(voidHtml.getStatusCode().value()).isEqualTo(200);
    assertThat(voidHtml.getHeaders().getETag()).isEqualTo(PRISTINE_VOID_TAG);
    assertThat(sha256((byte[]) voidHtml.getBody())).isEqualTo(PRISTINE_VOID_HTML_SHA256);
  }

  @Test
  void theLegacyAnswersAreDeterministicAcrossReconstructions() throws Exception {
    // Control: rebuilding the whole fixture yields the identical tags and payloads (no timestamps,
    // no randomness beyond the fixed boot id), so the pins above are stable known answers.
    TenantConfiguration tenant = legacyTenant();
    CrossDomainExtractSnapshot snapshot = CrossDomainExtractSnapshot.of(tenant.labelSources());
    SpringTemplateEngine engine = engine();

    DatasetDescriptionHandler first = new DatasetDescriptionHandler(tenant, engine);
    DatasetDescriptionHandler second = new DatasetDescriptionHandler(tenant, engine);
    ResponseEntity<?> firstVoid = first.describe(voidRequest("text/turtle", null));
    ResponseEntity<?> secondVoid = second.describe(voidRequest("text/turtle", null));
    assertThat(firstVoid.getHeaders().getETag()).isEqualTo(secondVoid.getHeaders().getETag());
    assertThat((byte[]) firstVoid.getBody()).isEqualTo((byte[]) secondVoid.getBody());
    assertThat(firstVoid.getHeaders().getETag()).isEqualTo(PRISTINE_VOID_TAG);
  }
}
