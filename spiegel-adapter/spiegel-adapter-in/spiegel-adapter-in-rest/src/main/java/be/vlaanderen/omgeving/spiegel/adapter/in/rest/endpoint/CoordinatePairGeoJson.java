package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

/**
 * Parses the lexical form of a coordinate-pair geometry literal — a GeoSPARQL-style CRS prefix
 * followed by exactly two whitespace-separated JSON numbers, e.g. {@code
 * <http://www.opengis.net/def/crs/EPSG/0/31370> 148799 170699} — into a GeoJSON {@code Point}
 * geometry object (FR-HTML-07, second half; feature 091, ADR 0119), so the interactive map island
 * of an HTML document page can embed the position of the described resource next to the WKT
 * geometries of {@link WktGeoJson}.
 *
 * <p>The CRS prefix is <strong>mandatory</strong>: a pair is mapped only when its lexical form
 * declares its CRS, because a bare pair declares no CRS and no axis order and SPieGeL does not
 * guess — no magnitude heuristics, no axis-order coin flip, no appeal to the GeoSPARQL default CRS.
 * The CRS is interpreted exactly as in {@link WktGeoJson} (ADR 0086), recognised by the last
 * segment of its IRI: {@code CRS84} or {@code EPSG/0/4326} pass the coordinates through verbatim as
 * longitude/latitude as written — but only while both are finite doubles, because a valid JSON
 * number can overflow (e.g. {@code 1e999}) and would otherwise reach the GeoJSON and Leaflet as
 * Infinity, a silent wrong map — {@code EPSG/0/31370} converts easting/northing with {@link
 * BelgianLambert72} (EPSG:15929, stated accuracy 1 m, Belgium onshore), and any other CRS returns
 * {@code null}.
 *
 * <p>Every ambiguous or invalid form returns {@code null} — no prefix, a missing closing {@code >},
 * a blank {@code <>} prefix, an unsupported CRS, one or three numbers, non-numeric tokens, {@code
 * EMPTY}, a comma-separated form, a number that is not a finite double, or a Lambert position that
 * does not convert to a finite coordinate — so the page degrades to the existing map viewer link
 * only, never a wrong map, and never fails.
 *
 * <p>The pair form and the WKT grammar are disjoint lexical shapes (WKT requires a geometry
 * keyword, the pair form requires two bare numbers), so a valid WKT literal never takes the pair
 * path and existing WKT behaviour is untouched. The shared pieces — the JSON-number check, the
 * last-segment CRS rule and the plain-number rendering — are reused from {@link WktGeoJson}.
 */
final class CoordinatePairGeoJson {

  private CoordinatePairGeoJson() {}

  /**
   * The GeoJSON {@code Point} geometry object of a coordinate-pair lexical form, e.g. {@code
   * <http://www.opengis.net/def/crs/OGC/1.3/CRS84> 4.3517 50.8503} becomes {@code
   * {"type":"Point","coordinates":[4.3517,50.8503]}}; {@code null} when the form is ambiguous,
   * malformed, its CRS is not supported or a number is not a finite double.
   */
  static String toGeoJson(String lexicalForm) {
    if (lexicalForm == null) {
      return null;
    }
    String text = lexicalForm.trim();
    // The mandatory GeoSPARQL-style CRS prefix: <http://…/CRS84> 4.3517 50.8503. Without it the
    // pair is ambiguous and degrades to the map viewer link only — SPieGeL does not guess.
    if (!text.startsWith("<")) {
      return null;
    }
    int close = text.indexOf('>');
    if (close < 0) {
      return null;
    }
    String crs = text.substring(1, close).trim();
    if (crs.isEmpty()) {
      return null;
    }
    // The CRS is interpreted exactly as in WktGeoJson (ADR 0086): WGS84 passes the coordinates
    // through verbatim, Belgian Lambert 1972 is converted to WGS84, any other CRS degrades to the
    // map viewer link only — never a wrong map.
    String code = WktGeoJson.crsCode(crs);
    boolean lambert;
    if (code.equals("CRS84") || code.equals("4326")) {
      lambert = false;
    } else if (code.equals("31370")) {
      lambert = true;
    } else {
      return null;
    }
    // The body: exactly two whitespace-separated JSON numbers and nothing else.
    String body = text.substring(close + 1).trim();
    if (body.isEmpty()) {
      return null;
    }
    String[] tokens = body.split("\\s+");
    if (tokens.length != 2 || !WktGeoJson.isNumber(tokens[0]) || !WktGeoJson.isNumber(tokens[1])) {
      return null;
    }
    if (!lambert) {
      // WGS84: longitude/latitude as written, emitted verbatim, as in WktGeoJson — but only while
      // both numbers are finite doubles. A valid JSON number can overflow (e.g. 1e999) and would
      // otherwise reach the GeoJSON and Leaflet as Infinity, a silent wrong map, so it degrades
      // like any other invalid pair. (The grammar admits no literal NaN/Infinity tokens; overflow
      // is the only way a valid token becomes non-finite.)
      if (!Double.isFinite(Double.parseDouble(tokens[0]))
          || !Double.isFinite(Double.parseDouble(tokens[1]))) {
        return null;
      }
      return "{\"type\":\"Point\",\"coordinates\":[" + tokens[0] + "," + tokens[1] + "]}";
    }
    double[] lonLat =
        BelgianLambert72.toWgs84LonLat(
            Double.parseDouble(tokens[0]), Double.parseDouble(tokens[1]));
    if (lonLat == null) {
      return null;
    }
    return "{\"type\":\"Point\",\"coordinates\":["
        + WktGeoJson.number(lonLat[0])
        + ","
        + WktGeoJson.number(lonLat[1])
        + "]}";
  }
}
