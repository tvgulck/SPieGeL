package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import java.net.URI;
import java.time.LocalDate;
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
 * AC-2.5 request-level tag behaviour, shown with <strong>real {@link DocumentEndpointHandler} and
 * {@link DatasetDescriptionHandler} requests</strong> — not {@link EntityTags#matches}
 * self-comparisons (spec 094, ADR 0122, decision 9, as amended).
 *
 * <p>Two tenants share <strong>identical</strong> dataset metadata and endpoints; only the explicit
 * cross-domain label-source component differs. Because the VOID tag digests the tenant id, the
 * <em>data</em> version, the release date and the rendered model — none of which the cross-domain
 * component touches — the only digest input that moves is the appended snapshot material. The
 * assertions therefore isolate the cross-domain effect precisely:
 *
 * <ul>
 *   <li>the VOID <strong>RDF payload is byte-identical</strong> with and without the cross-domain
 *       extract (AC-1.4, ADR 0021 decision 8: cross-domain labels are presentation only, never RDF
 *       enrichment), while the shared <strong>tag conservatively moves</strong>;
 *   <li>the VOID <strong>HTML</strong> page renders the cross-domain label of the dataset
 *       publisher;
 *   <li>a request carrying a <strong>legacy</strong> (no-cross-domain) tag is answered {@code 200}
 *       with the full body, and one carrying the <strong>current</strong> tag is answered {@code
 *       304} — for both the document and the VOID handler.
 * </ul>
 *
 * <p>Scope limit (honest): these are single-configuration requests at one fixed boot id. They prove
 * the revalidation <em>mechanics</em> and that the cross-domain component moves the tags; they do
 * <strong>not</strong> show a content refresh, because {@link VocabularyLabels} keeps a static
 * label cache and the extract here is a fixed classpath resource. The real content-refresh evidence
 * — a refreshed extract at the same path, a refreshed visible label and a real {@code
 * InMemoryDescriptionCache} across two process JVMs — is the bootstrap module's {@code
 * CrossDomainRestartTest}.
 */
class CrossDomainHandlerTagTest {

  private static final String BOOT = "handler-tag-boot";
  private static final String DCT = "http://purl.org/dc/terms/";
  private static final String VOCABULARY = "vocabularies/test-vocabulary.ttl";
  private static final String CROSS_EXTRACT = "cross-domain/ac25-extract.ttl";
  private static final String PUBLISHER = "https://data.algemeen.example.org/id/concept/9001";

  private static final EndpointConfiguration ENDPOINT =
      new EndpointConfiguration(
          EndpointConfiguration.Kind.DOCUMENT,
          "/doc/{concept}/{id}",
          null,
          0,
          "{base}/id/{concept}/{id}");

  /** A tenant with fixed dataset metadata; only the label sources vary between the two variants. */
  private static TenantConfiguration tenant(TenantConfiguration.LabelSources labelSources) {
    return new TenantConfiguration(
        "example",
        URI.create("https://data.example.org"),
        "data.example.org",
        null,
        List.of(ENDPOINT),
        null,
        List.of(),
        List.of(),
        TenantConfiguration.DEFAULT_PAGE_SIZE,
        Map.of("dct", DCT),
        new TenantConfiguration.DatasetMetadata(
            "Example domain",
            null,
            URI.create(PUBLISHER),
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
        labelSources,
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

  private static TenantConfiguration.LabelSources legacySources() {
    return new TenantConfiguration.LabelSources(List.of(VOCABULARY), List.of());
  }

  private static TenantConfiguration.LabelSources crossDomainSources() {
    return new TenantConfiguration.LabelSources(List.of(VOCABULARY), List.of(CROSS_EXTRACT));
  }

  private static SpringTemplateEngine engine() {
    ClassLoaderTemplateResolver resolver =
        new ClassLoaderTemplateResolver(CrossDomainHandlerTagTest.class.getClassLoader());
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

  private static DocumentEndpointHandler documentHandler(TenantConfiguration tenant) {
    CrossDomainExtractSnapshot snapshot = CrossDomainExtractSnapshot.of(tenant.labelSources());
    return new DocumentEndpointHandler(
        tenant,
        tenant.endpoints().get(0),
        fixedGraph(),
        new StubDescriptionCache(),
        new EntityTags(BOOT, tenant, snapshot),
        engine(),
        noopMetrics(),
        null);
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

  private static final Map<String, String> DOC_PATH = Map.of("concept", "organisatie", "id", "42");

  @Test
  void voidRdfPayloadIsIdenticalButTheSharedTagMovesWithTheCrossDomainComponent() throws Exception {
    TenantConfiguration legacy = tenant(legacySources());
    TenantConfiguration crossDomain = tenant(crossDomainSources());
    SpringTemplateEngine engine = engine();
    DatasetDescriptionHandler legacyVoid = new DatasetDescriptionHandler(legacy, engine);
    DatasetDescriptionHandler crossVoid = new DatasetDescriptionHandler(crossDomain, engine);

    ResponseEntity<?> legacyRdf = legacyVoid.describe(voidRequest("text/turtle", null));
    ResponseEntity<?> crossRdf = crossVoid.describe(voidRequest("text/turtle", null));

    // AC-1.4: the RDF triples carry no extract enrichment — identical metadata, identical payload.
    assertThat((byte[]) crossRdf.getBody()).isEqualTo((byte[]) legacyRdf.getBody());
    // …but the shared tag conservatively moves, because the snapshot material joins the digest.
    assertThat(crossRdf.getHeaders().getETag()).isNotEqualTo(legacyRdf.getHeaders().getETag());

    // The HTML page, by contrast, renders the cross-domain label of the dataset publisher.
    ResponseEntity<?> legacyHtml = legacyVoid.describe(voidRequest("text/html", null));
    ResponseEntity<?> crossHtml = crossVoid.describe(voidRequest("text/html", null));
    String crossBody =
        new String((byte[]) crossHtml.getBody(), java.nio.charset.StandardCharsets.UTF_8);
    String legacyBody =
        new String((byte[]) legacyHtml.getBody(), java.nio.charset.StandardCharsets.UTF_8);
    assertThat(crossBody).contains("Een");
    assertThat(crossBody).isNotEqualTo(legacyBody);
    // The tag is variant-independent: HTML and RDF of one configuration share the same tag.
    assertThat(crossHtml.getHeaders().getETag()).isEqualTo(crossRdf.getHeaders().getETag());
  }

  @Test
  void voidRevalidationRejectsALegacyTagAndHonoursTheCurrentTag() {
    TenantConfiguration legacy = tenant(legacySources());
    TenantConfiguration crossDomain = tenant(crossDomainSources());
    SpringTemplateEngine engine = engine();
    String legacyTag =
        new DatasetDescriptionHandler(legacy, engine)
            .describe(voidRequest("text/turtle", null))
            .getHeaders()
            .getETag();
    DatasetDescriptionHandler crossVoid = new DatasetDescriptionHandler(crossDomain, engine);
    String crossTag = crossVoid.describe(voidRequest("text/turtle", null)).getHeaders().getETag();
    assertThat(crossTag).isNotEqualTo(legacyTag);

    // A client holding the LEGACY tag revalidates against the cross-domain configuration: the tag
    // no longer matches, so the full current representation is served (200), not a wrong 304.
    ResponseEntity<?> stale = crossVoid.describe(voidRequest("text/turtle", legacyTag));
    assertThat(stale.getStatusCode().value()).isEqualTo(200);
    assertThat(stale.getHeaders().getETag()).isEqualTo(crossTag);

    // A client holding the CURRENT tag is answered 304 without a re-render.
    ResponseEntity<?> fresh = crossVoid.describe(voidRequest("text/turtle", crossTag));
    assertThat(fresh.getStatusCode().value()).isEqualTo(304);
  }

  @Test
  void documentTagMovesWithTheCrossDomainComponentAndRevalidates() {
    TenantConfiguration legacy = tenant(legacySources());
    TenantConfiguration crossDomain = tenant(crossDomainSources());
    DocumentEndpointHandler legacyDoc = documentHandler(legacy);
    DocumentEndpointHandler crossDoc = documentHandler(crossDomain);

    String legacyTag =
        legacyDoc.describe(DOC_PATH, docRequest("text/turtle", null)).getHeaders().getETag();
    String crossTag =
        crossDoc.describe(DOC_PATH, docRequest("text/turtle", null)).getHeaders().getETag();
    // Same resource, same variant, same boot id — only the cross-domain component moves the tag.
    assertThat(crossTag).isNotEqualTo(legacyTag);

    // A client holding the LEGACY document tag revalidates against the cross-domain configuration.
    ResponseEntity<?> stale = crossDoc.describe(DOC_PATH, docRequest("text/turtle", legacyTag));
    assertThat(stale.getStatusCode().value()).isEqualTo(200);
    assertThat(stale.getHeaders().getETag()).isEqualTo(crossTag);

    // A client holding the CURRENT document tag is answered 304.
    ResponseEntity<?> fresh = crossDoc.describe(DOC_PATH, docRequest("text/turtle", crossTag));
    assertThat(fresh.getStatusCode().value()).isEqualTo(304);
  }
}
