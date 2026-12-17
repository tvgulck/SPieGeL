package be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration;

import java.net.URI;
import java.util.List;

/**
 * One tenant as the web adapter matches it against incoming requests (ADR 0031, decision 6).
 *
 * @param id the tenant's name in the configuration
 * @param base the tenant's public address; every URL SPieGeL sends is formed from it
 * @param matchHost the host name that matches this tenant; {@code null} when matched by path only
 * @param matchPathPrefix the internal path prefix the reverse proxy forwards for this tenant,
 *     dropped before endpoint matching; {@code null} when matched by host only
 * @param endpoints the tenant's endpoints
 * @param jsonLdContext the path of the tenant's JSON-LD context on its own host, e.g. {@code
 *     /context/v1.jsonld}, referred to by the {@code @context} of its framed JSON-LD descriptions
 *     and by the {@code Link} header of their plain JSON variant (ADR 0017); {@code null} when the
 *     tenant configures none
 */
public record TenantConfiguration(
    String id,
    URI base,
    String matchHost,
    String matchPathPrefix,
    List<EndpointConfiguration> endpoints,
    String jsonLdContext) {

  /** Constructor without a JSON-LD context; the description then refers to no context URI. */
  public TenantConfiguration(
      String id,
      URI base,
      String matchHost,
      String matchPathPrefix,
      List<EndpointConfiguration> endpoints) {
    this(id, base, matchHost, matchPathPrefix, endpoints, null);
  }
}
