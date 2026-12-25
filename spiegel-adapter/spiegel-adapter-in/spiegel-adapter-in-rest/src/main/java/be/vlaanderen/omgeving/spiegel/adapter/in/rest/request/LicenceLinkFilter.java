package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Corrects the licence Link header for callers at a level with an override (FR-META-02, feature
 * 092, ADR 0120, decision 4). {@link TenantFilter} adds the tenant default licence header before
 * authentication runs, so every response stays byte-compatible, including early ones such as a
 * security-chain {@code 401}; this filter runs right after {@link AuthenticationFilter}, when the
 * caller's level is known, and replaces that early header with the resolved licence when an
 * override applies. Handlers that compose their own Link headers write the resolved licence
 * themselves (their header replaces the early one), and default-facing catalogue-metadata requests
 * are left untouched, so a response never carries two licence links and never contradicts its
 * embedded data.
 */
@Component
// After AuthenticationFilter (-90), so the caller's level attribute is set; before the handlers.
@Order(-80)
public class LicenceLinkFilter extends OncePerRequestFilter {

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    Object attribute = request.getAttribute(TenantResolver.TENANT_ATTRIBUTE);
    if (attribute instanceof TenantConfiguration tenant) {
      URI resolved = tenant.licenceFor(LicenceResolver.levelOf(request));
      URI defaultLicence = tenant.dataset() != null ? tenant.dataset().licence() : null;
      if (resolved != null
          && !resolved.equals(defaultLicence)
          && !LicenceResolver.isDefaultFacing(request, tenant)) {
        rewriteLicenceLink(response, resolved);
      }
    }
    chain.doFilter(request, response);
  }

  /** Replaces every existing licence Link value with the resolved one, keeping the other links. */
  private static void rewriteLicenceLink(HttpServletResponse response, URI resolved) {
    String licenceLink = "<" + resolved + ">; rel=\"license\"";
    List<String> kept = new ArrayList<>();
    for (String value : response.getHeaders("Link")) {
      if (!value.contains("rel=\"license\"")) {
        kept.add(value);
      }
    }
    if (kept.isEmpty()) {
      response.setHeader("Link", licenceLink);
      return;
    }
    response.setHeader("Link", kept.get(0));
    for (int i = 1; i < kept.size(); i++) {
      response.addHeader("Link", kept.get(i));
    }
    response.addHeader("Link", licenceLink);
  }
}
