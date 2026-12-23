package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;

/**
 * Chooses the language of an HTML page (FR-HTML-12, request flow step 7a): the {@code ?lang=}
 * parameter, then the {@code Accept-Language} header weighed against the languages the tenant
 * offers, then the tenant's default (its first configured language, {@code nl} when it configures
 * none). The language affects rendering only — never the queries or the cache — so it is not part
 * of the cache key. A response negotiated from the header carries {@code Vary: Accept-Language} and
 * every HTML response carries {@code Content-Language}.
 *
 * <p>Feature 089 (ADR 0117, decision 3): the {@code ?lang=} parameter is validated before it is
 * reflected into {@code <html lang>} and {@code Content-Language}. A syntactically ill-formed tag
 * is ignored and negotiation continues with the {@code Accept-Language} header and the tenant's
 * default; a well-formed tag must resolve against the tenant's offered languages — an exact match,
 * or a regional tag falling back to its offered base language ({@code nl-BE} → {@code nl}). A
 * tenant that offers no languages accepts any well-formed tag, so existing pins such as {@code
 * ?lang=es}, {@code ?lang=en} and the test-only {@code qaa} bundle keep passing there. Ignoring an
 * invalid value (rather than answering {@code 400}) adds no new error surface.
 */
public class LanguageNegotiator {

  /** The outcome of negotiating the page language. */
  public record Selection(String language, boolean byHeader) {}

  /** The query parameter that fixes the page language. */
  public static final String LANGUAGE_PARAMETER = "lang";

  /** The default page language when the tenant configures none. */
  public static final String DEFAULT_LANGUAGE = "nl";

  /**
   * The conservative BCP-47 shape of a well-formed language tag (ADR 0117, decision 3): an alpha
   * primary subtag of 1–8 characters, then zero or more hyphen-separated alphanumeric subtags of
   * 1–8 characters. The parameter is trimmed and lowercased before it is matched against this
   * shape, so {@code <script>} and {@code 123} are ill-formed and ignored.
   */
  private static final Pattern WELL_FORMED_TAG = Pattern.compile("[a-z]{1,8}(-[a-z0-9]{1,8})*");

  /**
   * Negotiates the page language of the request against the tenant's languages.
   *
   * @param request the incoming request
   * @param tenant the tenant the request matched
   * @return the chosen language and whether the {@code Accept-Language} header decided it
   */
  public Selection negotiate(HttpServletRequest request, TenantConfiguration tenant) {
    List<String> offered = tenant.languages() == null ? List.of() : tenant.languages();
    String tag = validatedLanguageParameter(request);
    if (tag != null) {
      String resolved = resolveOffered(offered, tag);
      if (resolved != null) {
        return new Selection(resolved, false);
      }
      // A well-formed tag the tenant does not offer is ignored, exactly like an ill-formed one:
      // negotiation continues with the Accept-Language header and the tenant's default.
    }
    String header = request.getHeader(HttpHeaders.ACCEPT_LANGUAGE);
    if (header != null && !header.isBlank() && !offered.isEmpty()) {
      String best = bestOffered(offered, header);
      if (best != null) {
        return new Selection(best, true);
      }
    }
    return new Selection(defaultLanguage(tenant), false);
  }

  /**
   * The {@code ?lang=} parameter of the request, trimmed and lowercased, or {@code null} when it is
   * absent, blank or syntactically ill-formed (ADR 0117, decision 3). A well-formed value is still
   * subject to resolution against the tenant's offered languages in {@link #negotiate}; this method
   * only checks the shape, so a caller without a tenant (the error page) can honour any well-formed
   * tag.
   *
   * @param request the incoming request
   * @return the normalised, well-formed language tag, or {@code null}
   */
  public static String validatedLanguageParameter(HttpServletRequest request) {
    String parameter = request.getParameter(LANGUAGE_PARAMETER);
    if (parameter == null || parameter.isBlank()) {
      return null;
    }
    String tag = parameter.trim().toLowerCase(Locale.ROOT);
    return WELL_FORMED_TAG.matcher(tag).matches() ? tag : null;
  }

  /**
   * Resolves a well-formed language tag against the tenant's offered languages (ADR 0117, decision
   * 3): an exact match wins; a regional tag falls back to its offered base language ({@code nl-BE}
   * → {@code nl}); a tenant that offers no languages accepts any well-formed tag. Returns {@code
   * null} when the tag resolves to nothing the tenant offers, in which case the parameter is
   * ignored.
   */
  private static String resolveOffered(List<String> offered, String tag) {
    if (offered.isEmpty()) {
      return tag;
    }
    for (String language : offered) {
      if (language.equalsIgnoreCase(tag)) {
        return language.toLowerCase(Locale.ROOT);
      }
    }
    int hyphen = tag.indexOf('-');
    if (hyphen > 0) {
      String base = tag.substring(0, hyphen);
      for (String language : offered) {
        if (language.equalsIgnoreCase(base)) {
          return language.toLowerCase(Locale.ROOT);
        }
      }
    }
    return null;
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
