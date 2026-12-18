package be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * Renders an error as an HTML page for clients that prefer HTML (feature 005, ADR 0027): a browser
 * sending {@code Accept: text/html} — or no {@code Accept} at all — gets the {@code error}
 * template; every other client gets the {@code application/problem+json} body as before (FR-CN-10).
 */
public final class HtmlErrorPages {

  private HtmlErrorPages() {}

  /** Whether the request prefers an HTML error page over problem+json. */
  public static boolean prefersHtml(HttpServletRequest request) {
    String accept = request.getHeader(HttpHeaders.ACCEPT);
    return accept == null || accept.isBlank() || accept.contains(MediaType.TEXT_HTML_VALUE);
  }

  /** The licence of the request's tenant (FR-META-02), or {@code null} when it configures none. */
  public static String licenceOf(HttpServletRequest request) {
    Object attribute = request.getAttribute(TenantResolver.TENANT_ATTRIBUTE);
    if (attribute instanceof TenantConfiguration tenant
        && tenant.dataset() != null
        && tenant.dataset().licence() != null) {
      return tenant.dataset().licence().toString();
    }
    return null;
  }

  /**
   * Renders the error page with the {@code error} template.
   *
   * @param templateEngine the Thymeleaf engine
   * @param request the incoming request, for the tenant's licence in the footer
   * @param status the HTTP status
   * @param title the problem title
   * @param detail the problem detail
   * @param instance the {@code urn:uuid:} request identifier, may be {@code null}
   * @return the HTML error response
   */
  public static ResponseEntity<String> render(
      SpringTemplateEngine templateEngine,
      HttpServletRequest request,
      HttpStatus status,
      String title,
      String detail,
      String instance) {
    String licence = licenceOf(request);
    String html =
        templateEngine.process(
            "error",
            new Context(
                Locale.ENGLISH,
                Map.of(
                    "status",
                    status.value(),
                    "title",
                    title,
                    "detail",
                    detail,
                    "instance",
                    instance == null ? "" : instance,
                    "licence",
                    licence == null ? "" : licence)));
    return ResponseEntity.status(status)
        .contentType(MediaType.TEXT_HTML)
        .header(HttpHeaders.CACHE_CONTROL, status.is5xxServerError() ? "no-store" : "")
        .body(html);
  }
}
