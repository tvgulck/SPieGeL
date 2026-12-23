package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import java.util.ArrayList;
import java.util.List;

/**
 * Parses the lexical form of a WKT geometry literal into a GeoJSON geometry object (FR-HTML-06,
 * feature 053, phase 1), so the interactive map island of an HTML document page can embed the
 * geometry of the described resource as GeoJSON.
 *
 * <p>Phase 1 supports {@code POINT} and {@code POLYGON} (with any number of rings), in any letter
 * case, with an optional GeoSPARQL CRS prefix ({@code <…> POINT(…)}). The CRS is <strong>not
 * interpreted</strong> — the prefix is stripped and the coordinates are embedded as they are, like
 * the map viewer link of feature 032; interpreting the CRS is a later phase. Coordinates are
 * two-dimensional; a number is emitted verbatim when it is a valid JSON number.
 *
 * <p>Every other form — {@code LINESTRING}, {@code MULTIPOINT}, {@code MULTILINESTRING}, {@code
 * MULTIPOLYGON}, {@code GEOMETRYCOLLECTION}, the dimensional modifiers {@code Z}/{@code M}/{@code
 * ZM}, {@code EMPTY}, malformed input, or a number that is not a valid JSON number — returns {@code
 * null}, and the page degrades to the existing map viewer link only. The page never fails on a
 * geometry it does not support.
 */
public final class WktGeoJson {

  /** A JSON number, emitted verbatim into the GeoJSON output. */
  private static final String JSON_NUMBER = "-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?";

  private WktGeoJson() {}

  /**
   * The GeoJSON geometry object of a WKT lexical form, e.g. {@code POINT(1 2)} becomes {@code
   * {"type":"Point","coordinates":[1,2]}}; {@code null} when the form is not supported in phase 1.
   */
  public static String toGeoJson(String wkt) {
    if (wkt == null) {
      return null;
    }
    String text = wkt.trim();
    // The optional CRS prefix of a GeoSPARQL wktLiteral: <http://…/CRS84> POINT(1 2). The CRS is
    // not interpreted in phase 1; the prefix is stripped and the coordinates pass through as-is.
    if (text.startsWith("<")) {
      int close = text.indexOf('>');
      if (close < 0) {
        return null;
      }
      text = text.substring(close + 1).trim();
    }
    List<String> tokens = tokenize(text);
    if (tokens == null) {
      return null;
    }
    Parser parser = new Parser(tokens);
    String geometry = parser.geometry();
    return parser.atEnd() ? geometry : null;
  }

  /**
   * The tokens of a WKT text: parentheses, commas, and the words and numbers in between. Returns
   * {@code null} when the text holds a character that cannot start a token.
   */
  private static List<String> tokenize(String text) {
    List<String> tokens = new ArrayList<>();
    int index = 0;
    while (index < text.length()) {
      char c = text.charAt(index);
      if (Character.isWhitespace(c)) {
        index++;
      } else if (c == '(' || c == ')' || c == ',') {
        tokens.add(String.valueOf(c));
        index++;
      } else {
        int start = index;
        while (index < text.length()) {
          char current = text.charAt(index);
          if (Character.isWhitespace(current)
              || current == '('
              || current == ')'
              || current == ',') {
            break;
          }
          index++;
        }
        if (start == index) {
          return null;
        }
        tokens.add(text.substring(start, index));
      }
    }
    return tokens;
  }

  /** Whether a token is a valid JSON number, emitted verbatim into the GeoJSON output. */
  private static boolean isNumber(String token) {
    return token.matches(JSON_NUMBER);
  }

  /**
   * A recursive-descent parser over the tokens of one WKT geometry. Every parse method returns
   * {@code null} when the tokens do not match the supported grammar, so the caller degrades to the
   * map viewer link only.
   */
  private static final class Parser {

    private final List<String> tokens;
    private int position;

    private Parser(List<String> tokens) {
      this.tokens = tokens;
    }

    private boolean atEnd() {
      return position == tokens.size();
    }

    private String peek() {
      return atEnd() ? null : tokens.get(position);
    }

    private String next() {
      return atEnd() ? null : tokens.get(position++);
    }

    private boolean accept(String token) {
      if (token.equals(peek())) {
        position++;
        return true;
      }
      return false;
    }

    /** geometry := point | polygon */
    private String geometry() {
      String word = next();
      if (word == null) {
        return null;
      }
      if (word.equalsIgnoreCase("POINT")) {
        return point();
      }
      if (word.equalsIgnoreCase("POLYGON")) {
        return polygon();
      }
      // LINESTRING, MULTIPOINT, GEOMETRYCOLLECTION, a dimensional modifier, …: not supported.
      return null;
    }

    /** point := {@code (} position {@code )} — the POINT keyword is already consumed. */
    private String point() {
      if (!accept("(")) {
        return null;
      }
      String position = position();
      if (position == null || !accept(")")) {
        return null;
      }
      return "{\"type\":\"Point\",\"coordinates\":" + position + "}";
    }

    /** polygon := {@code (} ring ({@code ,} ring)* {@code )} — the POLYGON keyword is consumed. */
    private String polygon() {
      if (!accept("(")) {
        return null;
      }
      List<String> rings = new ArrayList<>();
      String ring = ring();
      if (ring == null) {
        return null;
      }
      rings.add(ring);
      while (accept(",")) {
        ring = ring();
        if (ring == null) {
          return null;
        }
        rings.add(ring);
      }
      if (!accept(")")) {
        return null;
      }
      return "{\"type\":\"Polygon\",\"coordinates\":[" + String.join(",", rings) + "]}";
    }

    /** ring := {@code (} position ({@code ,} position)* {@code )} */
    private String ring() {
      if (!accept("(")) {
        return null;
      }
      List<String> positions = new ArrayList<>();
      String position = position();
      if (position == null) {
        return null;
      }
      positions.add(position);
      while (accept(",")) {
        position = position();
        if (position == null) {
          return null;
        }
        positions.add(position);
      }
      if (!accept(")")) {
        return null;
      }
      return "[" + String.join(",", positions) + "]";
    }

    /** position := NUMBER NUMBER, emitted verbatim as a GeoJSON position {@code [x,y]}. */
    private String position() {
      String x = next();
      String y = next();
      if (x == null || y == null || !isNumber(x) || !isNumber(y)) {
        return null;
      }
      return "[" + x + "," + y + "]";
    }
  }
}
