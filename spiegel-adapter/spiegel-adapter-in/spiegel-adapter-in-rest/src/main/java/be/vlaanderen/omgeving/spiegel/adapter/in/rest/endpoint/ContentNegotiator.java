package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidRequestException;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.NotAcceptableException;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

/**
 * Chooses the RDF format of a description, manually and in SPieGeL's own order (FR-3, FR-CN-02): a
 * format suffix first, then the {@code _format} query parameter, then the {@code Accept} header
 * weighed against SPieGeL's preference order. Spring's own negotiation is not used, because it
 * keeps the client's order at equal quality and cannot tell the handler how the format was chosen.
 *
 * <p>The {@code Accept} header is parsed here, including quality values (AC-3.5): the most specific
 * matching media range decides a format's quality (RFC 9110), so {@code * /*;q=0.1,
 * text/turtle;q=0} excludes Turtle. A header that cannot be parsed gives a {@code 400} {@code
 * invalid-request} (AC-3.17); media type parameters such as a JSON-LD {@code profile} are accepted
 * and ignored (AC-3.16). With no {@code Accept} header, or only {@code * /*}, every format is
 * equally acceptable and Turtle wins by preference (AC-3.4).
 *
 * <p>Feature 003 also accepts {@code application/json} (FR-CN-11, ADR 0017 decision 6): it is the
 * plain JSON variant of the JSON-LD format, served with the same framed document and the context in
 * a {@code Link} header. When both {@code application/json} and {@code application/ld+json} match
 * with equal quality, the RDF media type {@code application/ld+json} wins.
 */
public class ContentNegotiator {

  /** The outcome of negotiating the request's format. */
  public record Negotiation(List<RdfFormat.Variant> candidates, boolean byAccept, boolean html) {

    /**
     * The RDF variants to try, best first. A suffix or {@code _format} gives exactly one variant;
     * an {@code Accept} header gives every acceptable variant, best first. {@code html} tells
     * whether the HTML page is served instead (feature 005, ADR 0027): HTML is the default when the
     * client sends no {@code Accept} header, and wins when the client asks for {@code text/html}
     * with at least the best quality of the RDF formats.
     */
    public Negotiation {
      if (html && !candidates.isEmpty()) {
        // keep candidates for the Link headers, but html wins
      }
    }
  }

  /** The format token of the HTML page: suffix {@code .html} and {@code _format=html}. */
  public static final String HTML_TOKEN = "html";

  /** The media type of the HTML page (ADR 0027). */
  public static final MediaType HTML_MEDIA_TYPE = MediaType.TEXT_HTML;

  private static final Pattern MEDIA_RANGE =
      Pattern.compile("(\\*|[a-zA-Z0-9!#$&^_.'+-]+)\\s*/\\s*(\\*|[a-zA-Z0-9!#$&^_.'+-]+)");

  /**
   * Negotiates the format of the request.
   *
   * @param request the incoming request, with the format suffix already stripped into the {@link
   *     TenantFilter#FORMAT_SUFFIX_ATTRIBUTE} attribute
   * @return the candidate formats, best first, and whether they came from the {@code Accept} header
   * @throws InvalidRequestException when a suffix and {@code _format} disagree (AC-3.13) or the
   *     {@code Accept} header cannot be parsed (AC-3.17)
   * @throws NotAcceptableException when {@code _format} names no offered format (AC-3.12)
   */
  public Negotiation negotiate(HttpServletRequest request) {
    String suffix = (String) request.getAttribute(TenantFilter.FORMAT_SUFFIX_ATTRIBUTE);
    String parameter = request.getParameter("_format");
    boolean suffixHtml = suffix != null && suffix.equalsIgnoreCase("." + HTML_TOKEN);
    boolean parameterHtml = HTML_TOKEN.equalsIgnoreCase(parameter);
    if (suffixHtml && parameter != null && !parameterHtml) {
      throw new InvalidRequestException(
          "The format suffix .html and the _format parameter " + parameter + " disagree");
    }
    if (suffixHtml || parameterHtml) {
      return new Negotiation(List.of(), false, true);
    }
    RdfFormat suffixFormat = suffixFormat(request);
    RdfFormat parameterFormat = parameterFormat(request);
    if (suffixFormat != null || parameterFormat != null) {
      RdfFormat explicit = suffixFormat != null ? suffixFormat : parameterFormat;
      return new Negotiation(List.of(new RdfFormat.Variant(explicit)), false, false);
    }
    String accept = request.getHeader(HttpHeaders.ACCEPT);
    List<RdfFormat.Variant> ranked = rankByAccept(accept);
    if (accept == null || accept.isBlank()) {
      // Feature 005 (ADR 0027): HTML is the default format for a client that sends no Accept.
      return new Negotiation(ranked, true, true);
    }
    double htmlQ = htmlQuality(accept);
    double bestRdfQ = ranked.isEmpty() ? 0.0 : -qualityOf(ranked.get(0), parseAccept(accept));
    boolean html = htmlQ > 0 && htmlQ >= bestRdfQ;
    return new Negotiation(ranked, true, html);
  }

  /** The best quality at which the Accept header allows {@code text/html}; 0 when it does not. */
  private static double htmlQuality(String accept) {
    double best = 0.0;
    for (MediaRange range : parseAccept(accept)) {
      if (matches(HTML_MEDIA_TYPE, range) && range.quality() > best) {
        best = range.quality();
      }
    }
    return best;
  }

  private RdfFormat suffixFormat(HttpServletRequest request) {
    String suffix = (String) request.getAttribute(TenantFilter.FORMAT_SUFFIX_ATTRIBUTE);
    if (suffix == null) {
      return null;
    }
    // The filter only strips recognised suffixes, so this always finds a format.
    return RdfFormat.byToken(suffix)
        .orElseThrow(() -> new InvalidRequestException("Unknown format suffix: " + suffix));
  }

  private RdfFormat parameterFormat(HttpServletRequest request) {
    String format = request.getParameter("_format");
    if (format == null || format.isBlank()) {
      return null;
    }
    RdfFormat parameterFormat =
        RdfFormat.byToken(format)
            .orElseThrow(
                () ->
                    new NotAcceptableException(
                        "The _format parameter names no offered RDF format: " + format));
    RdfFormat suffixFormat = suffixFormat(request);
    if (suffixFormat != null && suffixFormat != parameterFormat) {
      throw new InvalidRequestException(
          "The format suffix "
              + suffixFormat.suffix()
              + " and the _format parameter "
              + format
              + " disagree");
    }
    return parameterFormat;
  }

  /**
   * Ranks the offered formats by the {@code Accept} header: highest quality first, ties broken by
   * SPieGeL's preference order (AC-3.6).
   *
   * @param accept the {@code Accept} header, or {@code null} when absent
   * @return the acceptable variants, best first; empty when the client accepts none of them
   * @throws InvalidRequestException when the header cannot be parsed (AC-3.17)
   */
  public List<RdfFormat.Variant> rankByAccept(String accept) {
    List<MediaRange> ranges = parseAccept(accept);
    List<RdfFormat.Variant> ranked = new ArrayList<>();
    for (RdfFormat format : RdfFormat.values()) {
      RdfFormat.Variant variant = variantOf(format, ranges);
      if (variant != null) {
        ranked.add(variant);
      }
    }
    // The sort is stable, so formats of equal quality keep SPieGeL's preference order (AC-3.6).
    ranked.sort(
        Comparator.comparingDouble((RdfFormat.Variant variant) -> -qualityOf(variant, ranges)));
    return ranked;
  }

  /**
   * Parses an {@code Accept} header into media ranges with their quality. Media type parameters
   * other than {@code q} are accepted and ignored (AC-3.16).
   */
  private static List<MediaRange> parseAccept(String accept) {
    List<MediaRange> ranges = new ArrayList<>();
    if (accept == null || accept.isBlank()) {
      // No Accept header: every format is acceptable (AC-3.4).
      ranges.add(new MediaRange("*", "*", 1.0));
      return ranges;
    }
    for (String element : accept.split(",")) {
      if (element.isBlank()) {
        continue;
      }
      String[] segments = element.split(";");
      Matcher matcher = MEDIA_RANGE.matcher(segments[0].trim());
      if (!matcher.matches()) {
        throw new InvalidRequestException("Cannot parse the Accept header: " + accept);
      }
      double quality = 1.0;
      for (int i = 1; i < segments.length; i++) {
        String parameter = segments[i].trim();
        int equals = parameter.indexOf('=');
        String name = (equals < 0 ? parameter : parameter.substring(0, equals)).trim();
        if (name.equalsIgnoreCase("q")) {
          String value = equals < 0 ? "" : parameter.substring(equals + 1).trim();
          quality = parseQuality(value, accept);
        }
      }
      ranges.add(new MediaRange(matcher.group(1), matcher.group(2), quality));
    }
    return ranges;
  }

  private static double parseQuality(String value, String accept) {
    double quality;
    try {
      quality = Double.parseDouble(value);
    } catch (NumberFormatException exception) {
      throw new InvalidRequestException("Cannot parse the Accept header: " + accept);
    }
    if (Double.isNaN(quality) || quality < 0 || quality > 1) {
      throw new InvalidRequestException("Cannot parse the Accept header: " + accept);
    }
    return quality;
  }

  /**
   * The quality a variant is offered with: the quality of the most specific media range that
   * matches it (RFC 9110), or {@code 0} when no range matches.
   */
  private static double qualityOf(RdfFormat.Variant variant, List<MediaRange> ranges) {
    int bestSpecificity = -1;
    double bestQuality = 0;
    for (MediaRange range : ranges) {
      if (matches(variant.mediaType(), range)) {
        int specificity = specificityOf(range);
        if (specificity > bestSpecificity) {
          bestSpecificity = specificity;
          bestQuality = range.quality;
        } else if (specificity == bestSpecificity) {
          bestQuality = Math.max(bestQuality, range.quality);
        }
      }
    }
    return bestSpecificity < 0 ? 0 : bestQuality;
  }

  /**
   * The variant a format is offered in, decided by the {@code Accept} media ranges: the format's
   * own media type, and for the JSON-LD format also plain {@code application/json} (FR-CN-11). The
   * most specific matching range decides, as RFC 9110 says; when {@code application/json} and
   * {@code application/ld+json} match with equal specificity and quality, the RDF media type wins.
   *
   * @return the variant with its quality above zero, or {@code null} when no range matches the
   *     format acceptably
   */
  private static RdfFormat.Variant variantOf(RdfFormat format, List<MediaRange> ranges) {
    int bestSpecificity = -1;
    double bestQuality = 0;
    MediaType bestMediaType = null;
    for (MediaRange range : ranges) {
      MediaType matched = matchedMediaType(format, range);
      if (matched == null) {
        continue;
      }
      int specificity = specificityOf(range);
      boolean better =
          specificity > bestSpecificity
              || (specificity == bestSpecificity
                  && (bestMediaType == null
                      || range.quality > bestQuality
                      || (range.quality == bestQuality
                          && matched.equals(format.mediaType())
                          && !bestMediaType.equals(format.mediaType()))));
      if (better) {
        bestSpecificity = specificity;
        bestQuality = range.quality;
        bestMediaType = matched;
      }
    }
    if (bestMediaType == null || bestQuality <= 0) {
      return null;
    }
    return new RdfFormat.Variant(format, bestMediaType);
  }

  /**
   * The media type of the format that a media range matches: the format's own media type, or, for
   * the JSON-LD format only, plain {@code application/json} (ADR 0017, decision 6).
   */
  private static MediaType matchedMediaType(RdfFormat format, MediaRange range) {
    if (matches(format.mediaType(), range)) {
      return format.mediaType();
    }
    if (format == RdfFormat.JSON_LD && matches(RdfFormat.JSON_MEDIA_TYPE, range)) {
      return RdfFormat.JSON_MEDIA_TYPE;
    }
    return null;
  }

  /** Whether a media range matches a media type. */
  private static boolean matches(MediaType mediaType, MediaRange range) {
    boolean typeMatches =
        range.type.equals("*") || range.type.equalsIgnoreCase(mediaType.getType());
    boolean subtypeMatches =
        range.subtype.equals("*") || range.subtype.equalsIgnoreCase(mediaType.getSubtype());
    return typeMatches && subtypeMatches;
  }

  /**
   * The specificity of a media range: {@code 0} for {@code *}&#47;{@code *}, 2 for {@code type/*}
   * and 3 for a full media type.
   */
  private static int specificityOf(MediaRange range) {
    return (range.type.equals("*") ? 0 : 2) + (range.subtype.equals("*") ? 0 : 1);
  }

  /** One media range of an {@code Accept} header, with its quality. */
  private record MediaRange(String type, String subtype, double quality) {}
}
