package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

class RedirectEndpointHandlerTest {

  private static final TenantConfiguration TENANT =
      new TenantConfiguration(
          "example", URI.create("https://data.example.org"), "data.example.org", null, List.of());

  private static final EndpointConfiguration ENDPOINT =
      new EndpointConfiguration(
          EndpointConfiguration.Kind.REDIRECT,
          "/id/{concept}/{id}",
          "/doc/{concept}/{id}",
          303,
          null);

  private final RedirectEndpointHandler handler = new RedirectEndpointHandler(TENANT, ENDPOINT);

  private static HttpServletRequest request(String queryString, String suffix) {
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getQueryString()).thenReturn(queryString);
    when(request.getAttribute(TenantFilter.FORMAT_SUFFIX_ATTRIBUTE)).thenReturn(suffix);
    return request;
  }

  @Test
  void redirectIsAbsoluteFromTenantBase() {
    var response =
        handler.redirect(Map.of("concept", "organisatie", "id", "42"), request(null, null));
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SEE_OTHER);
    assertThat(response.getHeaders().getFirst(HttpHeaders.LOCATION))
        .isEqualTo("https://data.example.org/doc/organisatie/42");
  }

  @Test
  void queryStringIsCarriedOver() {
    var response =
        handler.redirect(
            Map.of("concept", "organisatie", "id", "42"), request("_format=ttl", null));
    assertThat(response.getHeaders().getFirst(HttpHeaders.LOCATION))
        .isEqualTo("https://data.example.org/doc/organisatie/42?_format=ttl");
  }

  @Test
  void formatSuffixGoesAtTheEndOfTheLocationsPath() {
    var response =
        handler.redirect(Map.of("concept", "organisatie", "id", "42"), request(null, ".ttl"));
    assertThat(response.getHeaders().getFirst(HttpHeaders.LOCATION))
        .isEqualTo("https://data.example.org/doc/organisatie/42.ttl");
  }

  @Test
  void suffixComesBeforeTheQueryString() {
    var response =
        handler.redirect(
            Map.of("concept", "organisatie", "id", "42"), request("_format=nt", ".ttl"));
    assertThat(response.getHeaders().getFirst(HttpHeaders.LOCATION))
        .isEqualTo("https://data.example.org/doc/organisatie/42.ttl?_format=nt");
  }

  @Test
  void corsHeadersAreSet() {
    var response =
        handler.redirect(Map.of("concept", "organisatie", "id", "42"), request(null, null));
    assertThat(response.getHeaders().getFirst(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
        .isEqualTo("*");
    assertThat(response.getHeaders().getFirst(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS))
        .isEqualTo(HttpHeaders.LOCATION);
  }

  @Test
  void configuredStatusIsUsed() {
    EndpointConfiguration moved =
        new EndpointConfiguration(
            EndpointConfiguration.Kind.REDIRECT, "/old/{id}", "/doc/{id}", 301, null);
    var handler = new RedirectEndpointHandler(TENANT, moved);
    var response = handler.redirect(Map.of("id", "7"), request(null, null));
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.MOVED_PERMANENTLY);
    assertThat(response.getHeaders().getFirst(HttpHeaders.LOCATION))
        .isEqualTo("https://data.example.org/doc/7");
  }
}
