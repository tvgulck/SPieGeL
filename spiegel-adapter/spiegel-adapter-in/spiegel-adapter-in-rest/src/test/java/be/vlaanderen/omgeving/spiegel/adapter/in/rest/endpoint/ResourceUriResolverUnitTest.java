package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidRequestException;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidResourceUriException;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidResourceUriException.Kind;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Feature 093 (ADR 0121): the allowlist comparison table and the decode-once rules of the
 * uri-parameter resolver. The MockHttpServletRequest does not decode, so a value with a literal
 * space simulates a raw {@code +} in the query string, and a value with {@code %2F} stays encoded.
 *
 * <p>Feature 087 security review follow-up (raw fill, narrowed scope): the {@code PATH_TEMPLATE}
 * tests below pin the approved simple shapes — clear whole-segment, single-capture placeholders —
 * filled with the raw request-path pieces aligned against the decoded route match, and the approved
 * residual — every complex shape keeps the legacy decoded fill byte-identical, dangerous values
 * included, with no new refusal class. The request-backed tests set the request URI explicitly; the
 * decoded {@code pathVariables} map plays the role the route match gives it. These tests call only
 * {@link ResourceUriResolver#resolve}, whose signature is unchanged, so the whole class also runs
 * against the pre-follow-up production code: the simple-shape raw tests fail there (red-first) and
 * the residual tests pass there unchanged (byte-identity).
 */
class ResourceUriResolverUnitTest {

  private static final String BASE = "https://data.example.org";

  private static EndpointConfiguration endpoint(
      EndpointConfiguration.Resolver resolver, String path, String resource, String... accept) {
    return new EndpointConfiguration(
        EndpointConfiguration.Kind.DOCUMENT,
        path,
        null,
        0,
        resource,
        List.of(),
        "default",
        null,
        null,
        EndpointConfiguration.DESCRIBES_RESOURCE,
        null,
        resolver,
        List.of(accept));
  }

  private static TenantConfiguration tenant(String base, EndpointConfiguration endpoint) {
    return new TenantConfiguration(
        "example", URI.create(base), "data.example.org", null, List.of(endpoint));
  }

  private static MockHttpServletRequest request(String uri) {
    MockHttpServletRequest request = new MockHttpServletRequest();
    if (uri != null) {
      request.setParameter("uri", uri);
    }
    return request;
  }

  private static String resolve(
      TenantConfiguration tenant, EndpointConfiguration endpoint, MockHttpServletRequest request) {
    return ResourceUriResolver.resolve(tenant, endpoint, Map.of(), request);
  }

  private static void assertKind(
      Kind kind,
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      MockHttpServletRequest request) {
    assertThatExceptionOfType(InvalidResourceUriException.class)
        .isThrownBy(() -> resolve(tenant, endpoint, request))
        .satisfies(e -> assertThat(e.kind()).isEqualTo(kind));
  }

  private static EndpointConfiguration uriEndpoint(String... accept) {
    return endpoint(EndpointConfiguration.Resolver.URI_PARAMETER, "/describe", null, accept);
  }

  @Test
  void pathTemplateDelegatesUnchanged() {
    EndpointConfiguration endpoint =
        endpoint(
            EndpointConfiguration.Resolver.PATH_TEMPLATE,
            "/doc/{concept}/{id}",
            "{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("concept", "organisatie", "id", "42"), request(null));
    assertThat(uri).isEqualTo(BASE + "/id/organisatie/42");
  }

  @Test
  void uriParameterReturnsTheUriAsSent() {
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org/id/"));
    String uri = "https://data.example.org/id/organisatie/42";
    assertThat(resolve(tenant, uriEndpoint("https://data.example.org/id/"), request(uri)))
        .isEqualTo(uri);
  }

  @Test
  void aFragmentIsPartOfTheResourceUri() {
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org/id/"));
    String uri = "https://data.example.org/id/organisatie/42#term";
    assertThat(resolve(tenant, uriEndpoint("https://data.example.org/id/"), request(uri)))
        .isEqualTo(uri);
  }

  @Test
  void outsideTheAllowlistIsRefused() {
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org/id/"));
    assertKind(
        Kind.OUTSIDE_ALLOWLIST,
        tenant,
        uriEndpoint("https://data.example.org/id/"),
        request("https://evil.example.org/x"));
  }

  @Test
  void anEncodedSlashDoesNotBypassTheAllowlist() {
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org/id/"));
    assertKind(
        Kind.OUTSIDE_ALLOWLIST,
        tenant,
        uriEndpoint("https://data.example.org/id/"),
        request("https://data.example.org/id%2Fother"));
  }

  @Test
  void schemeAndHostCaseAndDefaultPortAreNormalised() {
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org/id/"));
    String uri = "HTTPS://DATA.EXAMPLE.ORG:443/id/42";
    assertThat(resolve(tenant, uriEndpoint("https://data.example.org/id/"), request(uri)))
        .isEqualTo(uri);
  }

  @Test
  void aNonDefaultPortMustMatchThePrefix() {
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org:8443/id/"));
    assertThat(
            resolve(
                tenant,
                uriEndpoint("https://data.example.org:8443/id/"),
                request("https://data.example.org:8443/id/42")))
        .isEqualTo("https://data.example.org:8443/id/42");
    assertKind(
        Kind.OUTSIDE_ALLOWLIST,
        tenant,
        uriEndpoint("https://data.example.org:8443/id/"),
        request("https://data.example.org/id/42"));
  }

  @Test
  void httpIsRefusedWhenTheTenantBaseIsHttps() {
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("http://data.example.org/id/"));
    assertKind(
        Kind.BAD_SCHEME,
        tenant,
        uriEndpoint("http://data.example.org/id/"),
        request("http://data.example.org/id/42"));
  }

  @Test
  void httpIsAllowedWhenTheTenantBaseItselfIsHttp() {
    TenantConfiguration tenant =
        tenant("http://data.example.org", uriEndpoint("http://data.example.org/id/"));
    String uri = "http://data.example.org/id/42";
    assertThat(resolve(tenant, uriEndpoint("http://data.example.org/id/"), request(uri)))
        .isEqualTo(uri);
  }

  @Test
  void userinfoIsRefused() {
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org/id/"));
    assertKind(
        Kind.USERINFO,
        tenant,
        uriEndpoint("https://data.example.org/id/"),
        request("https://user@data.example.org/id/42"));
  }

  @Test
  void aRelativeUriIsRefused() {
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org/id/"));
    assertKind(
        Kind.NOT_ABSOLUTE, tenant, uriEndpoint("https://data.example.org/id/"), request("/id/42"));
  }

  @Test
  void aBareAuthorityWithoutAPathIsRefused() {
    // The namespace/pad/localid split (ADR 0031, decision 11) reconstructs namespace + pad + "/" +
    // localid and cannot represent a URI without a path slash; a client-controlled bare authority
    // must answer 400 here, not a StringIndexOutOfBoundsException (500) in the split.
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org"));
    assertKind(
        Kind.NO_PATH,
        tenant,
        uriEndpoint("https://data.example.org"),
        request("https://data.example.org"));
    assertKind(
        Kind.NO_PATH,
        tenant,
        uriEndpoint("https://data.example.org"),
        request("https://data.example.org?query=1"));
    assertKind(
        Kind.NO_PATH,
        tenant,
        uriEndpoint("https://data.example.org"),
        request("https://data.example.org#fragment"));
  }

  @Test
  void anOverlongUriIsRefused() {
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org/id/"));
    String uri = "https://data.example.org/id/" + "x".repeat(2100);
    assertKind(Kind.TOO_LONG, tenant, uriEndpoint("https://data.example.org/id/"), request(uri));
  }

  @Test
  void aBlankUriIsRefused() {
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org/id/"));
    assertKind(Kind.EMPTY, tenant, uriEndpoint("https://data.example.org/id/"), request(" "));
  }

  @Test
  void aMissingUriIsRefused() {
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org/id/"));
    assertKind(Kind.MISSING, tenant, uriEndpoint("https://data.example.org/id/"), request(null));
  }

  @Test
  void aRepeatedUriIsRefused() {
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org/id/"));
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addParameter("uri", "https://data.example.org/id/42");
    request.addParameter("uri", "https://data.example.org/id/43");
    assertKind(Kind.REPEATED, tenant, uriEndpoint("https://data.example.org/id/"), request);
  }

  @Test
  void aLiteralSpaceSimulatingARawPlusIsRefused() {
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org/id/"));
    assertKind(
        Kind.INVALID_URI,
        tenant,
        uriEndpoint("https://data.example.org/id/"),
        request("https://data.example.org/id/a b"));
  }

  @Test
  void anEncodedPlusDecodesToALiteralPlusAndIsAcceptedAsSent() {
    // AC-2.3, other half: the client encodes a literal plus as %2B; the servlet decodes it once
    // and the resolver sees a literal '+', which is a valid URI path character, so the URI is
    // accepted and returned verbatim (MockHttpServletRequest does not decode; the value here is
    // the already-decoded parameter value).
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org/id/"));
    String uri = "https://data.example.org/id/a+b";
    assertThat(resolve(tenant, uriEndpoint("https://data.example.org/id/"), request(uri)))
        .isEqualTo(uri);
  }

  @Test
  void aListParameterCombinationIsRefused() {
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org/id/"));
    MockHttpServletRequest request = request("https://data.example.org/id/42");
    request.setParameter("_page", "2");
    assertKind(Kind.LIST_COMBINATION, tenant, uriEndpoint("https://data.example.org/id/"), request);
  }

  @Test
  void dotSegmentsAreInertDataAndPassTheAllowlist() {
    TenantConfiguration tenant = tenant(BASE, uriEndpoint("https://data.example.org/id/"));
    String uri = "https://data.example.org/id/../secret";
    assertThat(resolve(tenant, uriEndpoint("https://data.example.org/id/"), request(uri)))
        .isEqualTo(uri);
  }

  // ---- Feature 087 follow-up, narrowed scope: approved simple shapes, raw fill ----

  /** A request-backed call: the request URI as the client sent it, plus the decoded route map. */
  private static MockHttpServletRequest requestBacked(String requestUri) {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setRequestURI(requestUri);
    return request;
  }

  private static EndpointConfiguration pathEndpoint(String path, String resource) {
    return endpoint(EndpointConfiguration.Resolver.PATH_TEMPLATE, path, resource);
  }

  @Test
  void anOrdinaryRequestPathFillsExactlyAsBefore() {
    // Preservation: plain values fill exactly as the legacy decoded fill did.
    EndpointConfiguration endpoint =
        pathEndpoint("/doc/{concept}/{id}", "{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant,
            endpoint,
            Map.of("concept", "organisatie", "id", "42"),
            requestBacked("/doc/organisatie/42"));
    assertThat(uri).isEqualTo(BASE + "/id/organisatie/42");
  }

  @Test
  void aDecodedQuestionMarkStaysPathDataInASimpleTemplate() {
    // Red-first: the decoded map holds ?, and the legacy fill spliced a literal ? into the
    // resource URI; the raw fill keeps %3F as path data.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}", "{base}/id/{id}/tail");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(tenant, endpoint, Map.of("id", "?"), requestBacked("/doc/%3F"));
    assertThat(uri).isEqualTo(BASE + "/id/%3F/tail");
  }

  @Test
  void aDecodedPercentDoesNotSpliceAnEscapeAcrossTheBoundary() {
    // Red-first, the review counterexample: raw %25 with the resource template {base}/id/{id}2F.
    // The legacy fill spliced the decoded % against the template's literal 2F into %2F; the raw
    // fill keeps %25 and the template's 2F separate, giving %252F.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id:.{1,10}}", "{base}/id/{id}2F");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(tenant, endpoint, Map.of("id", "%"), requestBacked("/doc/%25"));
    assertThat(uri).isEqualTo(BASE + "/id/%252F");
  }

  @Test
  void anEncodedUnreservedCharacterKeepsItsRawSpelling() {
    // Compatibility impact of the raw spelling (product documentation): %41 stays %41, where the
    // legacy decoded fill re-spelled it as A.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(tenant, endpoint, Map.of("id", "A"), requestBacked("/doc/%41"));
    assertThat(uri).isEqualTo(BASE + "/id/%41");
  }

  @Test
  void utf8OctetsKeepTheirRawSpelling() {
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("id", "\u00e9"), requestBacked("/doc/%C3%A9"));
    assertThat(uri).isEqualTo(BASE + "/id/%C3%A9");
  }

  @Test
  void theHexCaseOfTheRawValueIsPreserved() {
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(tenant, endpoint, Map.of("id", "?"), requestBacked("/doc/%3f"));
    assertThat(uri).isEqualTo(BASE + "/id/%3f");
  }

  @Test
  void anEncodedSolidusStaysDataInsideItsOneSegment() {
    // Docs-review edge case: %2F must not change segment boundaries. Both the route match and the
    // alignment segment the raw path before any decoding, so a%2Fb is one piece whose decoded
    // content a/b equals the authoritative route value; the raw fill keeps %2F as data inside the
    // one segment, where the legacy decoded fill spliced a literal / and changed the structure.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}", "{base}/id/{id}/tail");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("id", "a/b"), requestBacked("/doc/a%2Fb"));
    assertThat(uri).isEqualTo(BASE + "/id/a%2Fb/tail");
  }

  @Test
  void anEncodedLiteralSegmentIsAlignedByDecodedContent() {
    // Literal segments may be percent-encoded too; the alignment compares decoded content, so the
    // request still aligns and the variable keeps its raw piece.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("id", "42"), requestBacked("/%64oc/%34%32"));
    assertThat(uri).isEqualTo(BASE + "/id/%34%32");
  }

  @Test
  void aMatrixSuffixIsCutLikeTheRouteCaptureCutsIt() {
    // The route capture never includes matrix parameters; the raw capture is cut at the same raw
    // semicolon, so %34%32;a=b yields the raw %34%32 against the authoritative decoded 42.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("id", "42"), requestBacked("/doc/%34%32;a=b"));
    assertThat(uri).isEqualTo(BASE + "/id/%34%32");
  }

  @Test
  void aMatrixParameterOnALiteralSegmentStillAligns() {
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("id", "42"), requestBacked("/doc;x=1/42"));
    assertThat(uri).isEqualTo(BASE + "/id/42");
  }

  @Test
  void aContextPathIsStrippedBeforeTheAlignment() {
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    MockHttpServletRequest request = requestBacked("/app/doc/%3F");
    request.setContextPath("/app");
    String uri = ResourceUriResolver.resolve(tenant, endpoint, Map.of("id", "?"), request);
    assertThat(uri).isEqualTo(BASE + "/id/%3F");
  }

  @Test
  void aConstraintRegexIsNeverMatchedAgainstTheRawText() {
    // The route match checked [0-9]+ against the decoded 42; the raw piece 4%32 would not match
    // the regex as raw text, and must not be re-checked — it is captured verbatim.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id:[0-9]+}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("id", "42"), requestBacked("/doc/4%32"));
    assertThat(uri).isEqualTo(BASE + "/id/4%32");
  }

  // ---- Approved residual: complex shapes keep the legacy decoded fill, byte-identical ----

  @Test
  void aMixedMultiCaptureSegmentKeepsTheLegacyDecodedFill() {
    // Residual pin: {a}-{b} is not an approved simple shape, so the legacy decoded fill answers,
    // byte-identical to the behaviour before the follow-up (this test passes on that code too).
    EndpointConfiguration endpoint = pathEndpoint("/docm/{a}-{b}", "{base}/id/{a}-{b}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("a", "42", "b", "x"), requestBacked("/docm/4%32-x"));
    assertThat(uri).isEqualTo(BASE + "/id/42-x");
  }

  @Test
  void aDangerousValueInAComplexShapeKeepsTheLegacyBehaviourWithoutAnyRefusal() {
    // Residual pin, dangerous value included: the decoded ? flows into the resource URI exactly as
    // before the follow-up, and no new 400/refusal class exists for complex shapes.
    EndpointConfiguration endpoint = pathEndpoint("/docm/{a}-{b}", "{base}/id/{a}/tail");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("a", "?", "b", "x"), requestBacked("/docm/%3F-x"));
    assertThat(uri).isEqualTo(BASE + "/id/?/tail");
  }

  @Test
  void aCatchAllKeepsTheLegacyDecodedFill() {
    // Residual pin: {*path} is a catch-all, not an approved simple shape.
    EndpointConfiguration endpoint = pathEndpoint("/files/{*path}", "{base}/files{path}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("path", "/a?b/c"), requestBacked("/files/a%3Fb/c"));
    assertThat(uri).isEqualTo(BASE + "/files/a?b/c");
  }

  @Test
  void theLegacyFillStillExpandsALiteralBaseTokenInsideAValue() {
    // Residual pin: the legacy iterative fill rescans substituted values and replaces {base}
    // last, so a value carrying a literal {base} token is expanded — byte-identical to the
    // pre-follow-up behaviour, documented as the approved residual of the narrowed scope.
    EndpointConfiguration endpoint = pathEndpoint("/docm/{a}-{b}", "{base}/id/{a}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    Map<String, String> pathVariables = new LinkedHashMap<>();
    pathVariables.put("a", "{base}");
    pathVariables.put("b", "x");
    String uri =
        ResourceUriResolver.resolve(tenant, endpoint, pathVariables, requestBacked("/docm/v-x"));
    assertThat(uri).isEqualTo(BASE + "/id/" + BASE);
  }

  // ---- No new refusal class, and no mislabeled client 400 ----

  @Test
  void anAlignmentFailureIsAServerErrorNotAClientRefusal() {
    // A simple template whose raw path contradicts the decoded route map (a trusted wrapper or
    // context mismatch, not a client error): a server error, never a 400 and never a silent
    // fallback to the decoded values.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    assertThatExceptionOfType(IllegalStateException.class)
        .isThrownBy(
            () ->
                ResourceUriResolver.resolve(
                    tenant, endpoint, Map.of("id", "42"), requestBacked("/doc/99")))
        .satisfies(e -> assertThat(e).isNotInstanceOf(InvalidRequestException.class));
  }

  @Test
  void aPieceCountMismatchIsAServerErrorNotAClientRefusal() {
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    assertThatExceptionOfType(IllegalStateException.class)
        .isThrownBy(
            () ->
                ResourceUriResolver.resolve(
                    tenant, endpoint, Map.of("id", "42"), requestBacked("/doc/42/extra")))
        .satisfies(e -> assertThat(e).isNotInstanceOf(InvalidRequestException.class));
  }

  @Test
  void aQuantifiedRegexTemplateKeepsTheRawQuestionMark() {
    // Review H1, the exact required case: /doc/{id:.{1,10}} + raw /doc/%3F + resource
    // {base}/id/{id}/tail. The route match decodes %3F to ? and matches the regex; the raw fill
    // keeps %3F as path data, where the legacy fill spliced a literal ? into the URI.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id:.{1,10}}", "{base}/id/{id}/tail");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(tenant, endpoint, Map.of("id", "?"), requestBacked("/doc/%3F"));
    assertThat(uri).isEqualTo(BASE + "/id/%3F/tail");
  }

  @Test
  void aStarRegexTemplateKeepsTheRawQuestionMark() {
    // Review H1: {id:.*} is a clear whole-segment single-capture shape and must raw-fill.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id:.*}", "{base}/id/{id}/tail");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(tenant, endpoint, Map.of("id", "?"), requestBacked("/doc/%3F"));
    assertThat(uri).isEqualTo(BASE + "/id/%3F/tail");
  }

  @Test
  void aBackslashRegexTemplateKeepsTheRawSpelling() {
    // Review H1: the backslash inside {id:\d+} is a regex operator, not static text.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id:\\d+}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("id", "42"), requestBacked("/doc/%34%32"));
    assertThat(uri).isEqualTo(BASE + "/id/%34%32");
  }

  @Test
  void aBracedCharClassRegexTemplateKeepsTheRawSpelling() {
    // Review H1: {id:[0-9]{2}} mixes brackets and braces inside the capture regex.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id:[0-9]{2}}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("id", "42"), requestBacked("/doc/%34%32"));
    assertThat(uri).isEqualTo(BASE + "/id/%34%32");
  }

  @Test
  void aCharacterClassQuestionMarkRegexTemplateKeepsTheRawQuestionMark() {
    // Turn 5 B1 counterexample, through the resolver: /doc/{id:[?]} + raw /doc/%3F + resource
    // {base}/id/{id}/tail. The route match decodes %3F to ? and matches the class; the raw fill
    // keeps %3F as path data, where the legacy fill spliced a literal ? into the URI.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id:[?]}", "{base}/id/{id}/tail");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(tenant, endpoint, Map.of("id", "?"), requestBacked("/doc/%3F"));
    assertThat(uri).isEqualTo(BASE + "/id/%3F/tail");
  }

  @Test
  void aPercentRegexTemplateKeepsTheRawPercentOffTheTemplateBoundary() {
    // Turn 5 B1 counterexample, through the resolver: /doc/{id:%} + raw /doc/%25 + resource
    // {base}/id/{id}2F. The raw fill keeps %25 and the template's literal 2F separate, giving
    // %252F, where the legacy fill spliced the decoded % against 2F into %2F.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id:%}", "{base}/id/{id}2F");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(tenant, endpoint, Map.of("id", "%"), requestBacked("/doc/%25"));
    assertThat(uri).isEqualTo(BASE + "/id/%252F");
  }

  @Test
  void alternationAnchoredAndRestrictiveRegexTemplatesKeepTheRawSpelling() {
    // Turn 5: dictionary-independent eligibility through the resolver - alternation, anchors, an
    // empty alternative and a restrictive class are all clear whole-segment single-capture shapes.
    EndpointConfiguration alternation = pathEndpoint("/doc/{id:a|b}", "{base}/id/{id}/tail");
    assertThat(
            ResourceUriResolver.resolve(
                tenant(BASE, alternation),
                alternation,
                Map.of("id", "a"),
                requestBacked("/doc/%61")))
        .isEqualTo(BASE + "/id/%61/tail");
    EndpointConfiguration anchored = pathEndpoint("/doc/{id:^a$}", "{base}/id/{id}/tail");
    assertThat(
            ResourceUriResolver.resolve(
                tenant(BASE, anchored), anchored, Map.of("id", "a"), requestBacked("/doc/a")))
        .isEqualTo(BASE + "/id/a/tail");
    EndpointConfiguration emptyAlternative = pathEndpoint("/doc/{id:a|}", "{base}/id/{id}/tail");
    assertThat(
            ResourceUriResolver.resolve(
                tenant(BASE, emptyAlternative),
                emptyAlternative,
                Map.of("id", "a"),
                requestBacked("/doc/%61")))
        .isEqualTo(BASE + "/id/%61/tail");
    EndpointConfiguration restrictive = pathEndpoint("/doc/{id:[a-z]{3}}", "{base}/id/{id}/tail");
    assertThat(
            ResourceUriResolver.resolve(
                tenant(BASE, restrictive),
                restrictive,
                Map.of("id", "abc"),
                requestBacked("/doc/%61bc")))
        .isEqualTo(BASE + "/id/%61bc/tail");
  }

  @Test
  void anEncodedStaticTemplateLiteralAlignsOnItsLiveRoutedShape() {
    // Probed with a real routed request on this stack: /doc%25/{id} routes /doc%2525/42, because
    // Spring compares the request piece's decoded value (doc%25) against the template static text
    // as written. The alignment mirrors that comparison; normalizing the template side too would
    // break this live route.
    EndpointConfiguration endpoint = pathEndpoint("/doc%25/{id}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("id", "42"), requestBacked("/doc%2525/42"));
    assertThat(uri).isEqualTo(BASE + "/id/42");
  }

  @Test
  void aMatrixBearingStaticTemplateLiteralAlignsViaAnEncodedSemicolon() {
    // Probed with a real routed request on this stack: /doc;x=1/{id} routes /doc%3Bx=1/42 - the
    // encoded semicolon is data, so the decoded piece equals the static text as written.
    EndpointConfiguration endpoint = pathEndpoint("/doc;x=1/{id}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("id", "42"), requestBacked("/doc%3Bx=1/42"));
    assertThat(uri).isEqualTo(BASE + "/id/42");
  }

  @Test
  void aCharacterClassBraceThatSpringRejectsKeepsTheLegacyFill() {
    // Review turn 6 H1, through the resolver: {id:[{?]} is valid Java regex, but Spring's own
    // PathPattern parser rejects it (probed: "Expected close capture character after variable
    // name }"), so no route can exist for the template. Eligibility mirrors Spring's parser
    // exactly — the legacy fill answers with no new refusal and no server error.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id:[{?]}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(tenant, endpoint, Map.of("id", "{"), requestBacked("/doc/%7B"));
    assertThat(uri).isEqualTo(BASE + "/id/{");
  }

  @Test
  void aSelfSpellingStaticWildcardKeepsTheLegacyFill() {
    // Review turn 7 B1, through the resolver: the raw piece spells the wildcard template piece
    // verbatim (or in encoded form), so decoded equality holds — but the static wildcard proves
    // complex and the legacy fill answers, byte-identical to HEAD (passes on the pre-follow-up
    // code). Probed with real routed requests: all of these route on this stack.
    EndpointConfiguration endpoint = pathEndpoint("/doc/a*/{id}", "{base}/id/{id}/tail");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    assertThat(
            ResourceUriResolver.resolve(
                tenant, endpoint, Map.of("id", "?"), requestBacked("/doc/a*/%3F")))
        .isEqualTo(BASE + "/id/?/tail");
    assertThat(
            ResourceUriResolver.resolve(
                tenant, endpoint, Map.of("id", "?"), requestBacked("/doc/a%2A/%3F")))
        .isEqualTo(BASE + "/id/?/tail");
    EndpointConfiguration question = pathEndpoint("/doc/a?/{id}", "{base}/id/{id}/tail");
    assertThat(
            ResourceUriResolver.resolve(
                tenant(BASE, question),
                question,
                Map.of("id", "?"),
                requestBacked("/doc/a%3F/%3F")))
        .isEqualTo(BASE + "/id/?/tail");
  }

  @Test
  void aMixedCaptureWildcardKeepsTheLegacyFill() {
    // Review turn 7 M2, through the resolver: {id}* routes raw /doc/%3F with the capture spanning
    // the whole piece (probed) — the independent outer-structure check still proves complex and
    // the legacy fill answers, byte-identical to HEAD.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}*", "{base}/id/{id}/tail");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    assertThat(
            ResourceUriResolver.resolve(
                tenant, endpoint, Map.of("id", "?"), requestBacked("/doc/%3F")))
        .isEqualTo(BASE + "/id/?/tail");
  }

  @Test
  void aZeroWidthCatchAllKeepsTheLegacyFill() {
    // Review turn 7 M2: /files/{*path} routes raw /files/ with path=/ (probed); the proof answers
    // complex and the legacy fill answers, byte-identical to HEAD.
    EndpointConfiguration endpoint = pathEndpoint("/files/{*path}", "{base}/files{path}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    assertThat(
            ResourceUriResolver.resolve(
                tenant, endpoint, Map.of("path", "/"), requestBacked("/files/")))
        .isEqualTo(BASE + "/files/");
  }

  @Test
  void aTrailingSlashDifferenceIsAContradictionNotALegacyFallback() {
    // Review turn 7 M1: probed on this stack, Spring 7 answers 404 for trailing-slash forms, so
    // Spring's own full match is null and the raw path contradicts the authoritative route match
    // — a server error, never a silent legacy fallback for a simple shape.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}", "{base}/id/{id}/tail");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    assertThatExceptionOfType(IllegalStateException.class)
        .isThrownBy(
            () ->
                ResourceUriResolver.resolve(
                    tenant, endpoint, Map.of("id", "42"), requestBacked("/doc/42/")))
        .satisfies(e -> assertThat(e).isNotInstanceOf(InvalidRequestException.class));
    EndpointConfiguration trailing = pathEndpoint("/doc/{id}/", "{base}/id/{id}/tail");
    assertThatExceptionOfType(IllegalStateException.class)
        .isThrownBy(
            () ->
                ResourceUriResolver.resolve(
                    tenant(BASE, trailing), trailing, Map.of("id", "42"), requestBacked("/doc/42")))
        .satisfies(e -> assertThat(e).isNotInstanceOf(InvalidRequestException.class));
  }

  @Test
  void aComplexTemplateDirectCallWithAMismatchedRawUriKeepsTheLegacyFill() {
    // Review turns 8-10, the early-return direct-invocation branch through the resolver, narrowed
    // to this specific case only: the {id}suffix piece fails the outer-brace predicate (it ends
    // with "suffix", not "}") — an early structure failure that returns Complex BEFORE any mini
    // match — so this direct call with a non-empty template-mismatched request URI keeps the
    // legacy fill, byte-identical to HEAD, no server error imposed. This is NOT generalized to
    // outer-braced mixed forms such as {a}-{b}: those are mini-matched first and a null mini
    // match on a direct mismatch answers Contradiction/500 (pinned by
    // anOuterBracedMixedDirectMismatchIsAContradictionNotLegacy). (The existing Contradiction
    // tests pin the otherwise-proven simple case.)
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}suffix", "{base}/id/{id}/tail");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(tenant, endpoint, Map.of("id", "?"), requestBacked("/doc/42"));
    assertThat(uri).isEqualTo(BASE + "/id/?/tail");
  }

  @Test
  void anOuterBracedMixedDirectMismatchIsAContradictionNotLegacy() {
    // Review turn 9, the exact documented direct-call branch, alongside the early-return
    // {id}suffix legacy test above: /doc/{a}-{b} PASSES the outer-brace predicate, so the piece
    // is mini-matched first; raw /doc/42 lacks the mandatory "-" and the mini match is null, so
    // the proof answers Contradiction and the resolver throws a server error — NOT the legacy
    // fill. This is direct-call behavior outside the request-backed contract: a request-backed
    // call always matched the route (the raw path contains "-"), mini-matches with two variables
    // and proves Complex -> legacy (pinned by aMixedMultiCaptureSegmentKeepsTheLegacyDecodedFill),
    // so no request-backed bypass is exposed. Red on HEAD, which has no proof at all.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{a}-{b}", "{base}/id/{a}/{b}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    Map<String, String> pathVariables = new LinkedHashMap<>();
    pathVariables.put("a", "?");
    pathVariables.put("b", "x");
    assertThatExceptionOfType(IllegalStateException.class)
        .isThrownBy(
            () ->
                ResourceUriResolver.resolve(
                    tenant, endpoint, pathVariables, requestBacked("/doc/42")))
        .satisfies(e -> assertThat(e).isNotInstanceOf(InvalidRequestException.class));
  }

  @Test
  void aNoCaptureTemplateDirectCallKeepsTheMapDrivenLegacyFill() {
    // Review turn 8 M1, other half of the qualified boundary: a template without captures keeps
    // the legacy map-driven fill even with extra map entries and a non-empty matching request URI
    // — the raw fill is template-driven and would leave the token in place, so the legacy residual
    // is retained, byte-identical to HEAD.
    EndpointConfiguration endpoint = pathEndpoint("/doc", "{base}/id/{extra}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(tenant, endpoint, Map.of("extra", "x"), requestBacked("/doc"));
    assertThat(uri).isEqualTo(BASE + "/id/x");
  }

  @Test
  void anOuterBraceEdgeCaseTemplateKeepsTheLegacyFill() {
    // Review turn 8 M2, through the resolver: {id}*} passes the startsWith/endsWith predicate
    // alone, but Spring's own parser rejects the template (probed), so the legacy fill answers —
    // no bypass, no code change forced. Byte-identical to HEAD.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}*}", "{base}/id/{id}/tail");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("id", "42"), requestBacked("/doc/42}"));
    assertThat(uri).isEqualTo(BASE + "/id/42/tail");
  }

  @Test
  void aPathVariableNamedBaseKeepsTheLegacyBehaviour() {
    // Review H2: {base} as a path variable collides with the reserved {base} token. The template
    // keeps the legacy fill, where the path variable wins - byte-identical to HEAD - instead of
    // the raw fill discarding the path variable or a new configuration refusal.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{base}", "{base}/id/{base}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("base", "evil"), requestBacked("/doc/evil"));
    assertThat(uri).isEqualTo("evil/id/evil");
  }

  @Test
  void aStaticWildcardTemplateKeepsTheLegacyBehaviour() {
    // Review B1: ? in static text is a Spring path wildcard, so /doc/a?/{id} routes /doc/ab/42
    // with id=42. The template keeps the legacy fill - byte-identical to HEAD - instead of
    // failing the alignment of a valid routed request with a server error.
    EndpointConfiguration endpoint = pathEndpoint("/doc/a?/{id}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    String uri =
        ResourceUriResolver.resolve(
            tenant, endpoint, Map.of("id", "42"), requestBacked("/doc/ab/42"));
    assertThat(uri).isEqualTo(BASE + "/id/42");
  }

  @Test
  void anExtraAuthoritativeMapEntryDoesNotChangeTheRawFill() {
    // Review turn 6 B1, the exact counterexample: /doc/{id} + raw /doc/%3F + decoded map
    // {id="?", extra="x"}. Extra map entries are irrelevant to the pieces actually present in
    // the template; the proven simple piece still raw-fills, so the resource keeps %3F as path
    // data instead of falling back to the legacy fill that would emit the decoded ?.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}", "{base}/id/{id}/tail");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    Map<String, String> pathVariables = new LinkedHashMap<>();
    pathVariables.put("id", "?");
    pathVariables.put("extra", "x");
    String uri =
        ResourceUriResolver.resolve(tenant, endpoint, pathVariables, requestBacked("/doc/%3F"));
    assertThat(uri).isEqualTo(BASE + "/id/%3F/tail");
  }

  @Test
  void aRequiredNameMissingFromTheMapIsAServerErrorNotALegacyFallback() {
    // Review turn 6: a required variable missing from the authoritative map on an otherwise
    // proven simple piece is server/wrapper misconfiguration — a server error, never an
    // automatic legacy fallback (which would silently emit decoded values) and never a client
    // 400.
    EndpointConfiguration endpoint = pathEndpoint("/doc/{id}", "{base}/id/{id}");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    assertThatExceptionOfType(IllegalStateException.class)
        .isThrownBy(
            () ->
                ResourceUriResolver.resolve(
                    tenant, endpoint, Map.of("other", "x"), requestBacked("/doc/%3F")))
        .satisfies(e -> assertThat(e).isNotInstanceOf(InvalidRequestException.class));
    assertThatExceptionOfType(IllegalStateException.class)
        .isThrownBy(
            () -> ResourceUriResolver.resolve(tenant, endpoint, Map.of(), requestBacked("/doc/42")))
        .satisfies(e -> assertThat(e).isNotInstanceOf(InvalidRequestException.class));
  }

  @Test
  void uriParameterResolutionNeverConsultsTheRawPath() {
    // URI_PARAMETER is untouched by the follow-up: the request URI plays no role at all.
    EndpointConfiguration endpoint =
        endpoint(
            EndpointConfiguration.Resolver.URI_PARAMETER,
            "/describe",
            null,
            "https://data.example.org/id/");
    TenantConfiguration tenant = tenant(BASE, endpoint);
    MockHttpServletRequest request = requestBacked("/doc/%3F");
    request.setParameter("uri", "https://data.example.org/id/42");
    assertThat(ResourceUriResolver.resolve(tenant, endpoint, Map.of(), request))
        .isEqualTo("https://data.example.org/id/42");
  }
}
