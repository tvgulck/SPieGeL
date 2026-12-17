package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * One {@code redirect} endpoint: answers with a {@code 303 See Other} (or the configured status) to
 * the endpoint's location template, filled in with the path variables. No data is consulted
 * (AC-1.2). The location is an absolute URI formed from the tenant's base (AC-1.1, AC-1.5), carries
 * over the format suffix at the end of its path (AC-1.9) and the query string (AC-1.3).
 */
public class RedirectEndpointHandler {

  private final TenantConfiguration tenant;
  private final EndpointConfiguration endpoint;

  public RedirectEndpointHandler(TenantConfiguration tenant, EndpointConfiguration endpoint) {
    this.tenant = tenant;
    this.endpoint = endpoint;
  }

  /**
   * Handles a request that matched this endpoint's path template.
   *
   * @param pathVariables the variables of the endpoint's path template
   * @param request the incoming request
   * @return the redirect response
   */
  public ResponseEntity<Void> redirect(
      @PathVariable Map<String, String> pathVariables, HttpServletRequest request) {
    String location = endpoint.location();
    for (Map.Entry<String, String> variable : pathVariables.entrySet()) {
      location = location.replace("{" + variable.getKey() + "}", variable.getValue());
    }
    location = location.replace("{base}", tenant.base().toString());
    String suffix = (String) request.getAttribute(TenantFilter.FORMAT_SUFFIX_ATTRIBUTE);
    if (suffix != null) {
      location = location + suffix;
    }
    if (!location.startsWith("http://") && !location.startsWith("https://")) {
      location = tenant.base() + (location.startsWith("/") ? location : "/" + location);
    }
    String query = request.getQueryString();
    if (query != null && !query.isEmpty()) {
      location = location + "?" + query;
    }
    return ResponseEntity.status(endpoint.status())
        .header(HttpHeaders.LOCATION, location)
        .header(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
        .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.LOCATION)
        .build();
  }
}
