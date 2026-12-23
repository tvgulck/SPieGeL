package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Parses the lexical form of a WKT geometry literal into a GeoJSON geometry object (FR-HTML-07,
 * feature 058 phase 2, building on feature 053 phase 1), so the interactive map island of an HTML
 * document page can embed the geometry of the described resource as GeoJSON.
 *
 * <p>Phase 2 supports {@code POINT}, {@code LINESTRING}, {@code POLYGON}, {@code MULTIPOINT} (with
 * or without the extra parentheses around each position), {@code MULTILINESTRING} and {@code
 * MULTIPOLYGON}, in any letter case, with an optional GeoSPARQL CRS prefix ({@code <…> POINT(…)}).
 * Unlike phase 1, the CRS <strong>is</strong> interpreted:
 *
 * <ul>
 *   <li>no prefix, a {@code CRS84} prefix or an {@code EPSG/0/4326} prefix: WGS84
 *       longitude/latitude — the coordinates pass through verbatim, as in phase 1 (a number is
 *       emitted verbatim when it is a valid JSON number), but only while both are finite doubles: a
 *       valid JSON number can overflow (e.g. {@code 1e999}) and would otherwise reach the GeoJSON
 *       and Leaflet as Infinity;
 *   <li>an {@code EPSG/0/31370} prefix: Belgian Lambert 1972 — every position is converted to WGS84
 *       with the documented EPSG:15929 transformation of {@link BelgianLambert72} (stated accuracy
 *       1 m, Belgium onshore);
 *   <li>any other CRS: {@code null} — the page degrades to the existing map viewer link only, never
 *       a wrong map.
 * </ul>
 *
 * <p>The CRS is recognised by the last segment of its IRI (after the last {@code /} or {@code :}),
 * so {@code <http://www.opengis.net/def/crs/EPSG/0/31370>} and {@code
 * <urn:ogc:def:crs:EPSG::31370>} both count as Belgian Lambert 1972.
 *
 * <p>Every other form — {@code GEOMETRYCOLLECTION}, the dimensional modifiers {@code Z}/{@code
 * M}/{@code ZM}, {@code EMPTY}, malformed input, a number that is not a valid JSON number, a WGS84
 * number that is not a finite double, or a Lambert position that does not convert to a finite
 * coordinate — returns {@code null}, and the page degrades to the existing map viewer link only.
 * The page never fails on a geometry it does not support.
 */
public final class WktGeoJson {

  /** A JSON number, emitted verbatim into the GeoJSON output. */
  private static final String JSON_NUMBER = "-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?";

  private WktGeoJson() {}

  /**
   * The GeoJSON geometry object of a WKT lexical form, e.g. {@code POINT(1 2)} becomes {@code
   * {"type":"Point","coordinates":[1,2]}}; {@code null} when the form or its CRS is not supported.
   */
  public static String toGeoJson(String wkt) {
    if (wkt == null) {
      return null;
    }
    String text = wkt.trim();
    // The optional CRS prefix of a GeoSPARQL wktLiteral: <http://…/CRS84> POINT(1 2).
    String crs = null;
    if (text.startsWith("<")) {
      int close = text.indexOf('>');
      if (close < 0) {
        return null;
      }
      crs = text.substring(1, close).trim();
      text = text.substring(close + 1).trim();
    }
    // Feature 058 (FR-HTML-07, phase 2): the CRS is interpreted. Without a prefix the GeoSPARQL
    // default applies (CRS84, WGS84 longitude/latitude); CRS84 and EPSG:4326 pass through
    // verbatim; Belgian Lambert 1972 (EPSG:31370) is converted to WGS84; any other CRS degrades
    // to the map viewer link only — never a wrong map.
    boolean lambert;
    if (crs == null) {
      lambert = false;
    } else {
      String code = crsCode(crs);
      if (code.equals("CRS84") || code.equals("4326")) {
        lambert = false;
      } else if (code.equals("31370")) {
        lambert = true;
      } else {
        return null;
      }
    }
    List<String> tokens = tokenize(text);
    if (tokens == null) {
      return null;
    }
    Parser parser = new Parser(tokens, lambert);
    String geometry = parser.geometry();
    return parser.atEnd() ? geometry : null;
  }

  /**
   * The CRS code of a GeoSPARQL CRS prefix: the last segment of the CRS IRI, after the last {@code
   * /} or {@code :} — e.g. {@code CRS84} for {@code <http://www.opengis.net/def/crs/OGC/1.3/CRS84>}
   * and {@code 31370} for {@code <http://www.opengis.net/def/crs/EPSG/0/31370>}. Package-private
   * since feature 091 for reuse by {@link CoordinatePairGeoJson}, which applies the same rule.
   */
  static String crsCode(String crsIri) {
    int separator = Math.max(crsIri.lastIndexOf('/'), crsIri.lastIndexOf(':'));
    return crsIri.substring(separator + 1);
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

  /**
   * Whether a token is a valid JSON number, emitted verbatim into the GeoJSON output.
   * Package-private since feature 091 for reuse by {@link CoordinatePairGeoJson}.
   */
  static boolean isNumber(String token) {
    return token.matches(JSON_NUMBER);
  }

  /**
   * A converted coordinate as a plain JSON number, without scientific notation. Package-private
   * since feature 091 for reuse by {@link CoordinatePairGeoJson}.
   */
  static String number(double value) {
    return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
  }

  /**
   * A recursive-descent parser over the tokens of one WKT geometry. Every parse method returns
   * {@code null} when the tokens do not match the supported grammar, so the caller degrades to the
   * map viewer link only.
   */
  private static final class Parser {

    private final List<String> tokens;
    private final boolean lambert;
    private int position;

    private Parser(List<String> tokens, boolean lambert) {
      this.tokens = tokens;
      this.lambert = lambert;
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

    /** geometry := point | lineString | polygon | multiPoint | multiLineString | multiPolygon */
    private String geometry() {
      String word = next();
      if (word == null) {
        return null;
      }
      if (word.equalsIgnoreCase("POINT")) {
        return point();
      }
      if (word.equalsIgnoreCase("LINESTRING")) {
        return lineString();
      }
      if (word.equalsIgnoreCase("POLYGON")) {
        return polygon();
      }
      if (word.equalsIgnoreCase("MULTIPOINT")) {
        return multiPoint();
      }
      if (word.equalsIgnoreCase("MULTILINESTRING")) {
        return multiLineString();
      }
      if (word.equalsIgnoreCase("MULTIPOLYGON")) {
        return multiPolygon();
      }
      // GEOMETRYCOLLECTION, a dimensional modifier (Z/M/ZM), EMPTY, …: not supported.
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

    /** lineString := positionList — the LINESTRING keyword is already consumed. */
    private String lineString() {
      String positions = positionList();
      return positions == null
          ? null
          : "{\"type\":\"LineString\",\"coordinates\":" + positions + "}";
    }

    /** polygon := polygonBody — the POLYGON keyword is already consumed. */
    private String polygon() {
      String rings = polygonBody();
      return rings == null ? null : "{\"type\":\"Polygon\",\"coordinates\":" + rings + "}";
    }

    /**
     * multiPoint := {@code (} item ({@code ,} item)* {@code )} — the MULTIPOINT keyword is already
     * consumed; an item is a position, with or without its own parentheses.
     */
    private String multiPoint() {
      String positions = parenthesisedList(this::multiPointItem);
      return positions == null
          ? null
          : "{\"type\":\"MultiPoint\",\"coordinates\":" + positions + "}";
    }

    /** multiPointItem := position | {@code (} position {@code )}. */
    private String multiPointItem() {
      if (accept("(")) {
        String position = position();
        return position != null && accept(")") ? position : null;
      }
      return position();
    }

    /**
     * multiLineString := {@code (} positionList ({@code ,} positionList)* {@code )} — the
     * MULTILINESTRING keyword is already consumed.
     */
    private String multiLineString() {
      String lines = parenthesisedList(this::positionList);
      return lines == null ? null : "{\"type\":\"MultiLineString\",\"coordinates\":" + lines + "}";
    }

    /**
     * multiPolygon := {@code (} polygonBody ({@code ,} polygonBody)* {@code )} — the MULTIPOLYGON
     * keyword is already consumed.
     */
    private String multiPolygon() {
      String polygons = parenthesisedList(this::polygonBody);
      return polygons == null
          ? null
          : "{\"type\":\"MultiPolygon\",\"coordinates\":" + polygons + "}";
    }

    /** positionList := {@code (} position ({@code ,} position)* {@code )} — a line or a ring. */
    private String positionList() {
      return parenthesisedList(this::position);
    }

    /** polygonBody := {@code (} positionList ({@code ,} positionList)* {@code )} — the rings. */
    private String polygonBody() {
      return parenthesisedList(this::positionList);
    }

    /** One element of a parenthesised, comma-separated list. */
    private interface ElementParser {
      String parse();
    }

    /**
     * A parenthesised, comma-separated list of elements: {@code (} element ({@code ,} element)*
     * {@code )}, emitted as a JSON array. Returns {@code null} when any element fails to parse.
     */
    private String parenthesisedList(ElementParser element) {
      if (!accept("(")) {
        return null;
      }
      List<String> elements = new ArrayList<>();
      String first = element.parse();
      if (first == null) {
        return null;
      }
      elements.add(first);
      while (accept(",")) {
        String next = element.parse();
        if (next == null) {
          return null;
        }
        elements.add(next);
      }
      if (!accept(")")) {
        return null;
      }
      return "[" + String.join(",", elements) + "]";
    }

    /**
     * position := NUMBER NUMBER — emitted verbatim as a GeoJSON position {@code [x,y]} in WGS84, or
     * converted from Belgian Lambert 1972 to WGS84 when the literal carries an EPSG:31370 prefix.
     */
    private String position() {
      String x = next();
      String y = next();
      if (x == null || y == null || !isNumber(x) || !isNumber(y)) {
        return null;
      }
      if (!lambert) {
        // WGS84: longitude/latitude as written, emitted verbatim — but only while both numbers
        // are finite doubles. A valid JSON number can overflow (e.g. 1e999) and would otherwise
        // reach the GeoJSON and Leaflet as Infinity, a silent wrong map, so it degrades like any
        // other invalid position. (The grammar admits no literal NaN/Infinity tokens; overflow is
        // the only way a valid token becomes non-finite.) Finite boundary values — Double.MAX_VALUE
        // and underflow to 0.0 — still pass through verbatim. The Lambert branch below is already
        // guarded by BelgianLambert72, which returns null for a non-finite input or result.
        if (!Double.isFinite(Double.parseDouble(x)) || !Double.isFinite(Double.parseDouble(y))) {
          return null;
        }
        return "[" + x + "," + y + "]";
      }
      double[] lonLat =
          BelgianLambert72.toWgs84LonLat(Double.parseDouble(x), Double.parseDouble(y));
      if (lonLat == null) {
        return null;
      }
      return "[" + number(lonLat[0]) + "," + number(lonLat[1]) + "]";
    }
  }
}
