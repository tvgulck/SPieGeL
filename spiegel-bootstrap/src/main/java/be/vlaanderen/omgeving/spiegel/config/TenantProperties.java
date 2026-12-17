package be.vlaanderen.omgeving.spiegel.config;

import java.net.URI;
import java.util.Map;

/**
 * One tenant (domain) of SPieGeL.
 *
 * @param base the tenant's public address; every URL SPieGeL sends is formed from it (ADR 0031,
 *     decision 7)
 * @param match the single rule that finds this tenant: a host name, a path prefix, or both (both
 *     must hold). May be omitted when SPieGeL serves a single tenant (AC-5.9)
 * @param defaultDataSource name of the tenant's default data source, used by endpoints that do not
 *     name one
 * @param endpoints the tenant's endpoints by name. When empty, SPieGeL applies the default set (ADR
 *     0031, decision 13)
 * @param jsonLdContext the path of the tenant's frozen JSON-LD context, served by SPieGeL itself
 *     (ADR 0017, decision 4), such as {@code /context/v1.jsonld}; may be omitted, in which case the
 *     tenant's descriptions refer to no context URI
 */
public record TenantProperties(
    URI base,
    Match match,
    String defaultDataSource,
    Map<String, EndpointProperties> endpoints,
    String jsonLdContext) {

  /** The rule that matches an incoming request to this tenant. */
  public record Match(String host, String pathPrefix) {}
}
