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
 */
public class ContentNegotiator {

  /** The outcome of negotiating the request's format. */
  public record Negotiation(List<RdfFormat> candidates, boolean byAccept) {

    /**
     * The formats to try, best first. A suffix or {@code _format} gives exactly one candidate; an
     * {@code Accept} header gives every acceptable format, best first.
     */
    public Negotiation {}
  }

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
    RdfFormat suffixFormat = suffixFormat(request);
    RdfFormat parameterFormat = parameterFormat(request);
    if (suffixFormat != null || parameterFormat != null) {
      RdfFormat explicit = suffixFormat != null ? suffixFormat : parameterFormat;
      return new Negotiation(List.of(explicit), false);
    }
    return new Negotiation(rankByAccept(request.getHeader(HttpHeaders.ACCEPT)), true);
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
   * @return the acceptable formats, best first; empty when the client accepts none of them
   * @throws InvalidRequestException when the header cannot be parsed (AC-3.17)
   */
  public List<RdfFormat> rankByAccept(String accept) {
    List<MediaRange> ranges = parseAccept(accept);
    List<RdfFormat> ranked = new ArrayList<>();
    for (RdfFormat format : RdfFormat.values()) {
      if (qualityOf(format, ranges) > 0) {
        ranked.add(format);
      }
    }
    ranked.sort(Comparator.comparingDouble((RdfFormat format) -> -qualityOf(format, ranges)));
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
   * The quality a format is offered with: the quality of the most specific media range that matches
   * it (RFC 9110), or {@code 0} when no range matches.
   */
  private static double qualityOf(RdfFormat format, List<MediaRange> ranges) {
    String type = format.mediaType().getType();
    String subtype = format.mediaType().getSubtype();
    int bestSpecificity = -1;
    double bestQuality = 0;
    for (MediaRange range : ranges) {
      boolean typeMatches = range.type.equals("*") || range.type.equalsIgnoreCase(type);
      boolean subtypeMatches = range.subtype.equals("*") || range.subtype.equalsIgnoreCase(subtype);
      if (typeMatches && subtypeMatches) {
        int specificity = (range.type.equals("*") ? 0 : 2) + (range.subtype.equals("*") ? 0 : 1);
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

  /** One media range of an {@code Accept} header, with its quality. */
  private record MediaRange(String type, String subtype, double quality) {}
}
