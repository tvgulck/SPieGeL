package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import java.util.Arrays;
import java.util.Optional;
import org.apache.jena.riot.Lang;
import org.springframework.http.MediaType;

/**
 * The five RDF formats a description is offered in (FR-3, FR-CN-01), declared in SPieGeL's order of
 * preference (FR-CN-08): Turtle, JSON-LD, N-Triples, RDF/XML, RDF/JSON. Each format has the media
 * type it is served with, the format suffix of its bookmarkable URL ({@code .ttl}, {@code .nt},
 * {@code .rdf}, {@code .jsonld}, {@code .rj}) and the Jena {@link Lang} that serialises it.
 */
public enum RdfFormat {
  TURTLE("text/turtle", "ttl", Lang.TURTLE),
  JSON_LD("application/ld+json", "jsonld", Lang.JSONLD),
  N_TRIPLES("application/n-triples", "nt", Lang.NTRIPLES),
  RDF_XML("application/rdf+xml", "rdf", Lang.RDFXML),
  RDF_JSON("application/rdf+json", "rj", Lang.RDFJSON);

  private final MediaType mediaType;
  private final String token;
  private final Lang lang;

  RdfFormat(String mediaType, String token, Lang lang) {
    this.mediaType = MediaType.parseMediaType(mediaType);
    this.token = token;
    this.lang = lang;
  }

  /** The media type the format is served with, without parameters. */
  public MediaType mediaType() {
    return mediaType;
  }

  /** The format's token in a URL suffix and in the {@code _format} parameter, without the dot. */
  public String token() {
    return token;
  }

  /** The format's URL suffix, dot included, e.g. {@code .ttl}. */
  public String suffix() {
    return "." + token;
  }

  /** The Jena language that serialises the format. */
  public Lang lang() {
    return lang;
  }

  /**
   * Finds the format by its URL suffix (with or without the leading dot) or {@code _format}
   * parameter value, e.g. {@code .ttl} or {@code ttl}.
   *
   * @param token the suffix or parameter value
   * @return the format, or empty when the token names no offered format
   */
  public static Optional<RdfFormat> byToken(String token) {
    if (token == null) {
      return Optional.empty();
    }
    String normalised = token.startsWith(".") ? token.substring(1) : token;
    return Arrays.stream(values())
        .filter(format -> format.token.equalsIgnoreCase(normalised))
        .findFirst();
  }
}
