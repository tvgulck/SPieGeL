package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidResourceUriException;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidResourceUriException.Kind;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Feature 093 (ADR 0121): the allowlist comparison table and the decode-once rules of the
 * uri-parameter resolver. The MockHttpServletRequest does not decode, so a value with a literal
 * space simulates a raw {@code +} in the query string, and a value with {@code %2F} stays encoded.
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
}
