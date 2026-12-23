package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import java.util.Arrays;
import java.util.Optional;
import org.apache.jena.riot.Lang;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotWritableException;

/**
 * The five RDF formats a description is offered in (FR-3, FR-CN-01), declared in SPieGeL's order of
 * preference (FR-CN-08): Turtle, JSON-LD, N-Triples, RDF/XML, RDF/JSON. Each format has the media
 * type it is served with, the format suffix of its bookmarkable URL ({@code .ttl}, {@code .nt},
 * {@code .rdf}, {@code .jsonld}, {@code .rj}) and the Jena {@link Lang} that serialises it.
 *
 * <p>Feature 003 offers the JSON-LD format in two media types: {@code application/ld+json} and, for
 * clients that ask for plain JSON, {@code application/json} with the same framed document and the
 * context in a {@code Link} header (ADR 0017, decision 6). The plain JSON variant has no suffix of
 * its own: {@code .jsonld} stays the bookmarkable URL of the JSON-LD description.
 */
public enum RdfFormat {
  TURTLE("text/turtle", "ttl", Lang.TURTLE),
  JSON_LD("application/ld+json", "jsonld", Lang.JSONLD),
  N_TRIPLES("application/n-triples", "nt", Lang.NTRIPLES),
  RDF_XML("application/rdf+xml", "rdf", Lang.RDFXML),
  RDF_JSON("application/rdf+json", "rj", Lang.RDFJSON);

  /**
   * The media type plain JSON is served as: the same framed JSON-LD document as {@code
   * application/ld+json}, with the context only in a {@code Link} header (ADR 0017, decision 6).
   */
  public static final MediaType JSON_MEDIA_TYPE = MediaType.parseMediaType("application/json");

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

  /**
   * The Jena language a model is serialised in for a response content type: the first offered
   * format compatible with the media type, Turtle when there is none. This is the language the Jena
   * model message converter writes a GET body in, so a body measured with it — for the {@code
   * Content-Length} of a HEAD response (FR-CN-09, feature 039) — is byte for byte the body a GET
   * delivers.
   *
   * @param mediaType the response's content type, or {@code null}
   * @return the language to serialise with
   * @throws HttpMessageNotWritableException when no offered format is compatible with the media
   *     type
   */
  public static Lang langOf(MediaType mediaType) {
    if (mediaType == null) {
      return Lang.TURTLE;
    }
    return Arrays.stream(values())
        .filter(format -> mediaType.isCompatibleWith(format.mediaType))
        .findFirst()
        .map(format -> format.lang)
        .orElseThrow(
            () -> new HttpMessageNotWritableException("Unsupported RDF media type: " + mediaType));
  }

  /**
   * One variant a description is served in: an RDF format in one media type. The JSON-LD format has
   * two variants — {@code application/ld+json}, with the context in the document, and plain {@code
   * application/json}, with the context in a {@code Link} header (ADR 0017, decision 6).
   *
   * @param format the RDF format, which decides the serialisation and the format suffix
   * @param mediaType the media type the variant is served with, which is part of the entity tag
   */
  public record Variant(RdfFormat format, MediaType mediaType) {

    /** The variant in the format's own media type. */
    public Variant(RdfFormat format) {
      this(format, format.mediaType());
    }

    /** Whether this is the plain JSON variant of the JSON-LD format. */
    public boolean plainJson() {
      return JSON_MEDIA_TYPE.equals(mediaType);
    }
  }
}
