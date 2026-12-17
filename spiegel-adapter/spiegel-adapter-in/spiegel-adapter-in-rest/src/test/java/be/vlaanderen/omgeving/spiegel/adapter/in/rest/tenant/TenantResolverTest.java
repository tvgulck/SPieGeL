package be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;

class TenantResolverTest {

  private static final TenantConfiguration HOST_TENANT =
      new TenantConfiguration(
          "example", URI.create("https://data.example.org"), "data.example.org", null, List.of());

  private static final TenantConfiguration PREFIX_TENANT =
      new TenantConfiguration(
          "prefixed", URI.create("https://prefix.example.org"), null, "/example", List.of());

  private static final TenantConfiguration SINGLE_TENANT =
      new TenantConfiguration(
          "only", URI.create("https://only.example.org"), null, null, List.of());

  private static HttpServletRequest request(String serverName, String uri, String remoteAddr) {
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getServerName()).thenReturn(serverName);
    when(request.getRequestURI()).thenReturn(uri);
    when(request.getRemoteAddr()).thenReturn(remoteAddr);
    return request;
  }

  @Test
  void singleTenantWithoutMatchAnswersEveryRequest() {
    TenantResolver resolver =
        new TenantResolver(new WebAdapterConfiguration(List.of(SINGLE_TENANT), List.of()));
    assertThat(resolver.resolve(request("anything.host", "/id/a/1", "10.0.0.1")))
        .contains(SINGLE_TENANT);
  }

  @Test
  void matchesByHostName() {
    TenantResolver resolver =
        new TenantResolver(new WebAdapterConfiguration(List.of(HOST_TENANT), List.of()));
    assertThat(resolver.resolve(request("data.example.org", "/id/a/1", "10.0.0.1")))
        .contains(HOST_TENANT);
    assertThat(resolver.resolve(request("other.host", "/id/a/1", "10.0.0.1"))).isEmpty();
  }

  @Test
  void matchesByPathPrefix() {
    TenantResolver resolver =
        new TenantResolver(new WebAdapterConfiguration(List.of(PREFIX_TENANT), List.of()));
    assertThat(resolver.resolve(request("any.host", "/example/id/a/1", "10.0.0.1")))
        .contains(PREFIX_TENANT);
    assertThat(resolver.resolve(request("any.host", "/id/a/1", "10.0.0.1"))).isEmpty();
  }

  @Test
  void pathPrefixWinsOverHostName() {
    TenantResolver resolver =
        new TenantResolver(
            new WebAdapterConfiguration(List.of(HOST_TENANT, PREFIX_TENANT), List.of()));
    // Both match: host data.example.org matches HOST_TENANT, path /example/... matches
    // PREFIX_TENANT.
    assertThat(resolver.resolve(request("data.example.org", "/example/id/a/1", "10.0.0.1")))
        .contains(PREFIX_TENANT);
  }

  @Test
  void forwardedHostIsUsedFromTrustedProxy() {
    TenantResolver resolver =
        new TenantResolver(new WebAdapterConfiguration(List.of(HOST_TENANT), List.of()));
    HttpServletRequest request = request("internal-node", "/id/a/1", "127.0.0.1");
    when(request.getHeader("X-Forwarded-Host")).thenReturn("data.example.org");
    assertThat(resolver.resolve(request)).contains(HOST_TENANT);
  }

  @Test
  void forwardedHostIsUsedFromConfiguredProxy() {
    TenantResolver resolver =
        new TenantResolver(new WebAdapterConfiguration(List.of(HOST_TENANT), List.of("10.0.0.5")));
    HttpServletRequest request = request("internal-node", "/id/a/1", "10.0.0.5");
    when(request.getHeader("X-Forwarded-Host")).thenReturn("data.example.org");
    assertThat(resolver.resolve(request)).contains(HOST_TENANT);
  }

  @Test
  void forwardedHostIsIgnoredFromUntrustedAddress() {
    TenantResolver resolver =
        new TenantResolver(new WebAdapterConfiguration(List.of(HOST_TENANT), List.of()));
    HttpServletRequest request = request("internal-node", "/id/a/1", "10.9.9.9");
    when(request.getHeader("X-Forwarded-Host")).thenReturn("data.example.org");
    // AC-1.10: the header is ignored, the real host matches no tenant.
    assertThat(resolver.resolve(request)).isEmpty();
  }
}
