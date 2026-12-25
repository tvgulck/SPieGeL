package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.DatasetDescriptionHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.PageEndpointHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.SparqlEndpointHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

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
   * for every caller, so a page never contradicts its own embedded data. Only responses that
   * actually emit an entity tag, such as {@code /.well-known/void}, keep it level-independent; the
   * front-page and SPARQL handlers emit neither {@code ETag} nor {@code Cache-Control}. Query
   * results on {@code /sparql} are not default-facing.
   *
   * <p>Error responses — status 400 or higher — and redirects (301, 302, 303, 307, 308) are never
   * default-facing: ADR 0120, decision 5 lists error pages and redirects among the responses that
   * carry the resolved per-level licence, whatever handler was selected. The HTML footer of an
   * error page already shows that resolved licence ({@code HtmlErrorPages} reads {@link
   * #licenceOf}), so the {@code Link} header must agree with it: a front page, service description
   * or dataset description that fails (a 406 on an unacceptable {@code Accept}, for example)
   * answers with the resolved licence, not the default, and a redirect issued by a default-facing
   * handler carries the resolved licence too. {@code 304 Not Modified} is not a redirect: it
   * revalidates the same representation, so the handler-based classification below still applies to
   * it and a default-facing resource keeps the default on its entity-tag answers.
   *
   * <p>Successful responses keep the default exactly when the handler the DispatcherServlet
   * selected is default-facing, read from {@link HandlerMapping#BEST_MATCHING_HANDLER_ATTRIBUTE} —
   * the attribute the dispatcher sets when it selects the handler, so pattern precedence, method
   * conditions, the tenant conditions and the context-path lookup are Spring's own and are never
   * re-implemented here. Default-facing handlers are the dataset description ({@link
   * DatasetDescriptionHandler}), the front page ({@link PageEndpointHandler}) and the SPARQL
   * endpoint ({@link SparqlEndpointHandler}) with a {@code null} or blank effective query — the
   * service description, read through {@link EffectiveQuery}, where a direct {@code
   * application/sparql-query} POST body takes precedence over the {@code query} parameter. Every
   * other selected handler — documents, collections, redirects, query results, the editor, events,
   * search, portal, static files, the fallback — carries the resolved licence, as does a response
   * without a selected handler.
   *
   * <p>Limits: the attribute exists only once the dispatcher has selected a handler, so this method
   * is meant to be called when the response is about to be committed (see {@code
   * LicenceLinkFilter}), not before the chain — called earlier it answers {@code false}, since no
   * selected handler is default-facing. The filter re-evaluates it at every commitment point and
   * normalizes the {@code Link} headers idempotently, so a status or header that changes late is
   * reclassified at the next point. The effective query of a direct POST is read through the
   * request attribute {@link EffectiveQuery} cached, so the handler and this classification read
   * the same string and the body is never consumed twice; on error and redirect statuses the query
   * is not read at all.
   *
   * @param request the request, after the dispatcher selected its handler
   * @param response the response being committed, for its status
   * @return whether the response keeps the tenant default licence
   * @throws IOException when the effective query of a direct POST body cannot be read
   */
  public static boolean isDefaultFacing(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    int status = response.getStatus();
    if (status >= 400 || isRedirect(status)) {
      return false;
    }
    Object attribute = request.getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE);
    Object handler =
        attribute instanceof HandlerMethod handlerMethod ? handlerMethod.getBean() : attribute;
    if (handler instanceof DatasetDescriptionHandler || handler instanceof PageEndpointHandler) {
      return true;
    }
    if (handler instanceof SparqlEndpointHandler) {
      return EffectiveQuery.isBlank(request);
    }
    return false;
  }

  /**
   * Whether the status is a redirect, which never keeps the default whatever handler issued it (ADR
   * 0120, decision 5 lists redirects among the level-resolved responses). {@code 304 Not Modified}
   * is deliberately not included: it revalidates the same representation instead of pointing
   * elsewhere.
   */
  private static boolean isRedirect(int status) {
    return status == HttpServletResponse.SC_MOVED_PERMANENTLY
        || status == HttpServletResponse.SC_MOVED_TEMPORARILY
        || status == HttpServletResponse.SC_SEE_OTHER
        || status == HttpServletResponse.SC_TEMPORARY_REDIRECT
        || status == HttpServletResponse.SC_PERMANENT_REDIRECT;
  }
}
