package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpHeaders;

/**
 * Chooses the language of an HTML page (FR-HTML-12, request flow step 7a): the {@code ?lang=}
 * parameter, then the {@code Accept-Language} header weighed against the languages the tenant
 * offers, then the tenant's default (its first configured language, {@code nl} when it configures
 * none). The language affects rendering only — never the queries or the cache — so it is not part
 * of the cache key. A response negotiated from the header carries {@code Vary: Accept-Language} and
 * every HTML response carries {@code Content-Language}.
 */
public class LanguageNegotiator {

  /** The outcome of negotiating the page language. */
  public record Selection(String language, boolean byHeader) {}

  /** The query parameter that fixes the page language. */
  public static final String LANGUAGE_PARAMETER = "lang";

  /** The default page language when the tenant configures none. */
  public static final String DEFAULT_LANGUAGE = "nl";

  /**
   * Negotiates the page language of the request against the tenant's languages.
   *
   * @param request the incoming request
   * @param tenant the tenant the request matched
   * @return the chosen language and whether the {@code Accept-Language} header decided it
   */
  public Selection negotiate(HttpServletRequest request, TenantConfiguration tenant) {
    String parameter = request.getParameter(LANGUAGE_PARAMETER);
    if (parameter != null && !parameter.isBlank()) {
      return new Selection(parameter.trim().toLowerCase(Locale.ROOT), false);
    }
    List<String> offered = tenant.languages() == null ? List.of() : tenant.languages();
    String header = request.getHeader(HttpHeaders.ACCEPT_LANGUAGE);
    if (header != null && !header.isBlank() && !offered.isEmpty()) {
      String best = bestOffered(offered, header);
      if (best != null) {
        return new Selection(best, true);
      }
    }
    return new Selection(defaultLanguage(tenant), false);
  }

  /** The tenant's default page language: its first configured language, {@code nl} otherwise. */
  public static String defaultLanguage(TenantConfiguration tenant) {
    List<String> offered = tenant.languages() == null ? List.of() : tenant.languages();
    return offered.isEmpty() ? DEFAULT_LANGUAGE : offered.get(0);
  }

  /** The best-quality offered language in the Accept-Language header, or {@code null}. */
  private static String bestOffered(List<String> offered, String header) {
    String best = null;
    double bestQuality = -1.0;
    for (String entry : header.split(",")) {
      String[] parts = entry.split(";");
      double quality = 1.0;
      for (int i = 1; i < parts.length; i++) {
        String part = parts[i].trim();
        if (part.startsWith("q=")) {
          try {
            quality = Double.parseDouble(part.substring(2));
          } catch (NumberFormatException ignored) {
            // A malformed quality leaves the default 1.0.
          }
        }
      }
      String tag = parts[0].trim().toLowerCase(Locale.ROOT);
      for (String language : offered) {
        if (tag.equals(language) || tag.startsWith(language + "-")) {
          if (quality > bestQuality) {
            best = language;
            bestQuality = quality;
          }
        }
      }
    }
    return best;
  }
}
