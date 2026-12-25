package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.DatasetDescriptionHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;

/**
 * Resolves the licence of a caller (FR-META-02, feature 092, ADR 0120): the per-level override of
 * the tenant's {@code licence-per-level} map with fallback to the tenant default, and the
 * default-facing catalogue-metadata requests that keep the default for every caller.
 */
public final class LicenceResolver {

  private LicenceResolver() {}

  /** The caller's access level name, {@code public} when the authentication filter set none. */
  public static String levelOf(HttpServletRequest request) {
    Object attribute = request.getAttribute(AuthenticationFilter.ACCESS_LEVEL_ATTRIBUTE);
    return attribute instanceof String level && !level.isBlank() ? level : "public";
  }

  /**
   * The licence that applies to the caller of this request, or {@code null} when the tenant
   * configures none for that level. A pure function of the configuration and the request's level;
   * no cached or boot-computed state (ADR 0120, decision 3).
   */
  public static URI licenceFor(HttpServletRequest request) {
    Object attribute = request.getAttribute(TenantResolver.TENANT_ATTRIBUTE);
    if (!(attribute instanceof TenantConfiguration tenant)) {
      return null;
    }
    return tenant.licenceFor(levelOf(request));
  }

  /** The same licence as the string the Link headers and HTML footers use. */
  public static String licenceOf(HttpServletRequest request) {
    URI licence = licenceFor(request);
    return licence != null ? licence.toString() : null;
  }

  /**
   * Whether this request is answered default-facing (ADR 0120, decision 5): the dataset description
   * at {@code /.well-known/void}, the tenant's front page and the SPARQL service description (the
   * no-query {@code /sparql} response) keep the tenant default licence in model, header and footer
   * for every caller, so a page never contradicts its own embedded data and its entity tag stays
   * level-independent. Query results on {@code /sparql} are not default-facing.
   *
   * <p>The SPARQL classification reads the effective query through {@link EffectiveQuery}: a direct
   * {@code application/sparql-query} POST body takes precedence over the {@code query} parameter,
   * and a {@code null} or blank effective query — no parameter, a blank parameter or a blank direct
   * body — is default-facing, exactly the requests the handler answers with the service
   * description.
   */
  public static boolean isDefaultFacing(HttpServletRequest request, TenantConfiguration tenant)
      throws IOException {
    String path = request.getRequestURI();
    if (DatasetDescriptionHandler.PATH.equals(path)) {
      return true;
    }
    for (EndpointConfiguration endpoint : tenant.endpoints()) {
      if (!endpoint.path().equals(path)) {
        continue;
      }
      if (endpoint.kind() == EndpointConfiguration.Kind.PAGE) {
        return true;
      }
      if (endpoint.kind() == EndpointConfiguration.Kind.SPARQL && EffectiveQuery.isBlank(request)) {
        return true;
      }
    }
    return false;
  }
}
