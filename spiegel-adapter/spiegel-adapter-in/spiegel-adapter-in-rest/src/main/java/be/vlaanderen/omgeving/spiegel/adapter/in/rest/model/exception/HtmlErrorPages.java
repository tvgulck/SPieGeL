package be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.InterfaceTexts;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.LanguageNegotiator;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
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
 *
 * <p>Feature 084 (FR-HTML-12, interface texts phase 3, ADR 0112): the fixed texts of the error
 * template — the request-identifier label and the licence label — follow the page language through
 * {@link InterfaceTexts}, carried on the model as the {@code texts} map, the same mechanism feature
 * 074 wired into the description views. The page language is negotiated like on any HTML page
 * ({@link LanguageNegotiator}: {@code ?lang=}, then {@code Accept-Language}, then the tenant's
 * default) when the request matched a tenant; a request that matched no tenant honours {@code
 * ?lang=} and otherwise falls back to the platform's default language, the language the template
 * hardcoded before this feature. The problem's own title and detail stay as the callers pass them —
 * they are the RFC 9457 problem data, shared with the problem+json answer, not interface texts. The
 * base bundle holds the current words, so a page in a language without a bundle renders
 * byte-identical to before; since feature 078 (ADR 0106) the default language nl renders Dutch on
 * purpose.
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
   * @param request the incoming request, for the tenant's licence in the footer and the page
   *     language of the interface texts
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
    LanguageNegotiator.Selection language = pageLanguageOf(request);
    String pageLang = language.language();
    // Feature 084 (ADR 0112): the error template's own fixed words are interface texts of the page
    // language. Every key is always present: SpEL map access fails on absent keys.
    InterfaceTexts texts = InterfaceTexts.of(pageLang);
    Map<String, String> textLabels = new LinkedHashMap<>();
    textLabels.put("requestIdLabel", texts.text(InterfaceTexts.REQUEST_ID_LABEL));
    textLabels.put("licenceLabel", texts.text(InterfaceTexts.LICENCE_LABEL));
    // Feature 089 (ADR 0117, decision 4): the skip link's text is an interface text too.
    textLabels.put("skipToContentLabel", texts.text(InterfaceTexts.SKIP_TO_CONTENT_LABEL));
    Map<String, Object> model = new LinkedHashMap<>();
    model.put("status", status.value());
    model.put("title", title);
    model.put("detail", detail);
    model.put("instance", instance == null ? "" : instance);
    model.put("licence", licence == null ? "" : licence);
    model.put("pageLang", pageLang);
    model.put("texts", textLabels);
    // Feature 089 (ADR 0117, decision 2; AC-1.1/AC-1.2): the Thymeleaf Locale matches the
    // negotiated page language instead of being fixed at English, and the response carries the same
    // language in Content-Language — the declared language and the content agree.
    String html =
        templateEngine.process("error", new Context(Locale.forLanguageTag(pageLang), model));
    ResponseEntity.BodyBuilder response =
        ResponseEntity.status(status)
            .contentType(MediaType.TEXT_HTML)
            .header(HttpHeaders.CONTENT_LANGUAGE, pageLang)
            .header(HttpHeaders.CACHE_CONTROL, status.is5xxServerError() ? "no-store" : "");
    if (language.byHeader()) {
      response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT_LANGUAGE);
    }
    return response.body(html);
  }

  /**
   * Renders the error page with the detail resolved from the interface texts of the negotiated page
   * language (feature 098, ADR 0126): the friendly message of a rejected list parameter is an
   * interface text, so a browser reads the error in the page language while the machine answer
   * keeps the technical problem+json detail. The language is negotiated exactly as in {@link
   * #render} — the same request resolves to the same language twice, deterministically.
   *
   * @param templateEngine the Thymeleaf engine
   * @param request the incoming request
   * @param status the HTTP status
   * @param title the problem title
   * @param detailKey the {@link InterfaceTexts} key of the friendly detail message
   * @param instance the {@code urn:uuid:} request identifier, may be {@code null}
   * @return the HTML error response
   */
  public static ResponseEntity<String> renderWithInterfaceText(
      SpringTemplateEngine templateEngine,
      HttpServletRequest request,
      HttpStatus status,
      String title,
      String detailKey,
      String instance) {
    String pageLang = pageLanguageOf(request).language();
    String detail = InterfaceTexts.of(pageLang).text(detailKey);
    return render(templateEngine, request, status, title, detail, instance);
  }

  /**
   * The page language of the error page (feature 084, ADR 0112): negotiated like on any HTML page
   * when the request matched a tenant — {@code ?lang=}, then {@code Accept-Language} against the
   * tenant's offered languages, then the tenant's default. A request that matched no tenant honours
   * a well-formed {@code ?lang=} (validated since feature 089, ADR 0117 decision 3) and otherwise
   * resolves to the platform's default language, the language the error template hardcoded before
   * feature 084.
   */
  private static LanguageNegotiator.Selection pageLanguageOf(HttpServletRequest request) {
    Object attribute = request.getAttribute(TenantResolver.TENANT_ATTRIBUTE);
    if (attribute instanceof TenantConfiguration tenant) {
      return new LanguageNegotiator().negotiate(request, tenant);
    }
    String tag = LanguageNegotiator.validatedLanguageParameter(request);
    return new LanguageNegotiator.Selection(
        tag != null ? tag : LanguageNegotiator.DEFAULT_LANGUAGE, false);
  }
}
