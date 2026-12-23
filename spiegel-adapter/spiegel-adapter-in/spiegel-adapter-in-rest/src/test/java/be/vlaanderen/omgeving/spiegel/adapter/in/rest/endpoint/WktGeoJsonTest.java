package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Feature 058 (FR-HTML-07, phase 2, building on feature 053): the WKT lexical form of a geometry
 * literal is parsed into a GeoJSON geometry object for the interactive map island — {@code POINT},
 * {@code LINESTRING}, {@code POLYGON}, {@code MULTIPOINT}, {@code MULTILINESTRING} and {@code
 * MULTIPOLYGON} — with the CRS interpreted: WGS84 (no prefix, {@code CRS84}, {@code EPSG:4326})
 * passes through verbatim, Belgian Lambert 1972 ({@code EPSG:31370}) is converted to WGS84 with the
 * documented EPSG:15929 transformation (stated accuracy 1 m, Belgium onshore; verified here against
 * PROJ reference points within 0.000001° ≈ 0.1 mm), and any other CRS, unsupported form or
 * malformed input degrades to {@code null}, so the page falls back to the map viewer link of
 * feature 032 only — never a wrong map.
 */
class WktGeoJsonTest {

  private static final String LAMBERT72 = "<http://www.opengis.net/def/crs/EPSG/0/31370> ";

  // Reference points computed with PROJ 9.8.1 (pyproj 3.8): the EPSG:31370 → EPSG:4326
  // best-available pipeline (inverse Belgian Lambert 72 + EPSG:15929 "BD72 to WGS 84 (3)").
  /** Grand Place, Brussels — Lambert 72 (148799.082, 170699.688). */
  private static final double[] GRAND_PLACE = {4.3516999960583185, 50.84670000283664};

  /** The Atomium, Brussels — Lambert 72 (147963.056, 176061.78). */
  private static final double[] ATOMIUM = {4.339800002860253, 50.89490000489961};

  /** Arlon, south-east Belgium — Lambert 72 (254729.735, 42285.201). */
  private static final double[] ARLON = {5.819999996222686, 49.68300000170729};

  /**
   * The verification tolerance: 0.000001° ≈ 0.1 mm. The implementation must reproduce PROJ to
   * floating-point noise; the end-to-end accuracy of the conversion is the stated 1 m of the
   * EPSG:15929 datum transformation, which dominates.
   */
  private static final double TOLERANCE_DEGREES = 0.000001;

  /** A GeoJSON position {@code [lon,lat]} inside the emitted geometry. */
  private static final Pattern POSITION =
      Pattern.compile("\\[(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?)\\]");

  /** All positions of an emitted GeoJSON geometry, as {@code [lon, lat]} pairs. */
  private static List<double[]> positionsOf(String geoJson) {
    List<double[]> positions = new ArrayList<>();
    Matcher matcher = POSITION.matcher(geoJson);
    while (matcher.find()) {
      positions.add(
          new double[] {
            Double.parseDouble(matcher.group(1)), Double.parseDouble(matcher.group(2))
          });
    }
    return positions;
  }

  @Test
  void pointBecomesAGeoJsonPoint() {
    assertThat(WktGeoJson.toGeoJson("POINT(1 2)"))
        .isEqualTo("{\"type\":\"Point\",\"coordinates\":[1,2]}");
  }

  @Test
  void pointAcceptsWhitespaceLowerCaseAndJsonNumbers() {
    assertThat(WktGeoJson.toGeoJson("point ( -1.5 2e1 )"))
        .isEqualTo("{\"type\":\"Point\",\"coordinates\":[-1.5,2e1]}");
  }

  @Test
  void theCrs84PrefixPassesThroughAsWgs84() {
    assertThat(WktGeoJson.toGeoJson("<http://www.opengis.net/def/crs/OGC/1.3/CRS84> POINT(1 2)"))
        .isEqualTo("{\"type\":\"Point\",\"coordinates\":[1,2]}");
  }

  @Test
  void theEpsg4326PrefixPassesThroughAsWgs84() {
    assertThat(WktGeoJson.toGeoJson("<http://www.opengis.net/def/crs/EPSG/0/4326> POINT(1 2)"))
        .isEqualTo("{\"type\":\"Point\",\"coordinates\":[1,2]}");
  }

  @Test
  void polygonBecomesAGeoJsonPolygon() {
    assertThat(WktGeoJson.toGeoJson("POLYGON((1 2, 3 4, 5 6, 1 2))"))
        .isEqualTo("{\"type\":\"Polygon\",\"coordinates\":[[[1,2],[3,4],[5,6],[1,2]]]}");
  }

  @Test
  void polygonWithAnInnerRingKeepsBothRings() {
    assertThat(WktGeoJson.toGeoJson("POLYGON((0 0, 4 0, 4 4, 0 0), (1 1, 2 1, 2 2, 1 1))"))
        .isEqualTo(
            "{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[4,0],[4,4],[0,0]],[[1,1],[2,1],[2,2],[1,1]]]}");
  }

  @Test
  void lineStringBecomesAGeoJsonLineString() {
    assertThat(WktGeoJson.toGeoJson("LINESTRING(1 2, 3 4)"))
        .isEqualTo("{\"type\":\"LineString\",\"coordinates\":[[1,2],[3,4]]}");
    assertThat(WktGeoJson.toGeoJson("linestring ( 1 2 , 3 4 , 5 6 )"))
        .isEqualTo("{\"type\":\"LineString\",\"coordinates\":[[1,2],[3,4],[5,6]]}");
  }

  @Test
  void multiPointBecomesAGeoJsonMultiPoint() {
    // Both WKT forms: with and without the parentheses around each position.
    assertThat(WktGeoJson.toGeoJson("MULTIPOINT(1 2, 3 4)"))
        .isEqualTo("{\"type\":\"MultiPoint\",\"coordinates\":[[1,2],[3,4]]}");
    assertThat(WktGeoJson.toGeoJson("MULTIPOINT((1 2), (3 4))"))
        .isEqualTo("{\"type\":\"MultiPoint\",\"coordinates\":[[1,2],[3,4]]}");
  }

  @Test
  void multiLineStringBecomesAGeoJsonMultiLineString() {
    assertThat(WktGeoJson.toGeoJson("MULTILINESTRING((1 2, 3 4), (5 6, 7 8))"))
        .isEqualTo("{\"type\":\"MultiLineString\",\"coordinates\":[[[1,2],[3,4]],[[5,6],[7,8]]]}");
  }

  @Test
  void multiPolygonBecomesAGeoJsonMultiPolygon() {
    assertThat(WktGeoJson.toGeoJson("MULTIPOLYGON(((1 2, 3 4, 5 6, 1 2)), ((7 8, 9 10, 7 8)))"))
        .isEqualTo(
            "{\"type\":\"MultiPolygon\",\"coordinates\":[[[[1,2],[3,4],[5,6],[1,2]]],[[[7,8],[9,10],[7,8]]]]}");
  }

  @Test
  void multiPolygonKeepsTheInnerRingsOfEachPolygon() {
    assertThat(
            WktGeoJson.toGeoJson(
                "MULTIPOLYGON(((0 0, 4 0, 4 4, 0 0), (1 1, 2 1, 2 2, 1 1)), ((5 5, 6 5, 6 6, 5 5)))"))
        .isEqualTo(
            "{\"type\":\"MultiPolygon\",\"coordinates\":[[[[0,0],[4,0],[4,4],[0,0]],[[1,1],[2,1],[2,2],[1,1]]],[[[5,5],[6,5],[6,6],[5,5]]]]}");
  }

  @Test
  void lambertPointConvertsToWgs84WithinTheStatedAccuracy() {
    // Grand Place, Brussels: Lambert 72 (148799.082, 170699.688) → WGS84, reference PROJ 9.8.1.
    String geoJson = WktGeoJson.toGeoJson(LAMBERT72 + "POINT(148799.082 170699.688)");
    assertThat(geoJson).startsWith("{\"type\":\"Point\",\"coordinates\":[");
    List<double[]> positions = positionsOf(geoJson);
    assertThat(positions).hasSize(1);
    assertThat(positions.get(0)[0]).isCloseTo(GRAND_PLACE[0], within(TOLERANCE_DEGREES));
    assertThat(positions.get(0)[1]).isCloseTo(GRAND_PLACE[1], within(TOLERANCE_DEGREES));
  }

  @Test
  void lambertReferencePointInTheSouthEastConvertsWithinTheStatedAccuracy() {
    // Arlon: the conversion holds nationwide, not only around Brussels. Reference PROJ 9.8.1.
    String geoJson = WktGeoJson.toGeoJson(LAMBERT72 + "POINT(254729.735 42285.201)");
    assertThat(geoJson).startsWith("{\"type\":\"Point\",\"coordinates\":[");
    List<double[]> positions = positionsOf(geoJson);
    assertThat(positions).hasSize(1);
    assertThat(positions.get(0)[0]).isCloseTo(ARLON[0], within(TOLERANCE_DEGREES));
    assertThat(positions.get(0)[1]).isCloseTo(ARLON[1], within(TOLERANCE_DEGREES));
  }

  @Test
  void lambertLineStringConvertsEveryPosition() {
    // Grand Place → the Atomium, both in Lambert 72; references PROJ 9.8.1.
    String geoJson =
        WktGeoJson.toGeoJson(LAMBERT72 + "LINESTRING(148799.082 170699.688, 147963.056 176061.78)");
    assertThat(geoJson).startsWith("{\"type\":\"LineString\",\"coordinates\":[");
    List<double[]> positions = positionsOf(geoJson);
    assertThat(positions).hasSize(2);
    assertThat(positions.get(0)[0]).isCloseTo(GRAND_PLACE[0], within(TOLERANCE_DEGREES));
    assertThat(positions.get(0)[1]).isCloseTo(GRAND_PLACE[1], within(TOLERANCE_DEGREES));
    assertThat(positions.get(1)[0]).isCloseTo(ATOMIUM[0], within(TOLERANCE_DEGREES));
    assertThat(positions.get(1)[1]).isCloseTo(ATOMIUM[1], within(TOLERANCE_DEGREES));
  }

  @Test
  void lambertMultiPolygonConvertsEveryPosition() {
    String geoJson =
        WktGeoJson.toGeoJson(
            LAMBERT72
                + "MULTIPOLYGON(((148799.082 170699.688, 147963.056 176061.78, 148799.082 170699.688)))");
    assertThat(geoJson).startsWith("{\"type\":\"MultiPolygon\",\"coordinates\":[");
    List<double[]> positions = positionsOf(geoJson);
    assertThat(positions).hasSize(3);
    assertThat(positions.get(0)[0]).isCloseTo(GRAND_PLACE[0], within(TOLERANCE_DEGREES));
    assertThat(positions.get(1)[0]).isCloseTo(ATOMIUM[0], within(TOLERANCE_DEGREES));
  }

  @Test
  void anUnsupportedCrsDegradesToNull() {
    // Belgian Lambert 2008 (EPSG:3812), UTM 31N (EPSG:32631) and any other CRS: never a wrong map.
    assertThat(WktGeoJson.toGeoJson("<http://www.opengis.net/def/crs/EPSG/0/3812> POINT(1 2)"))
        .isNull();
    assertThat(WktGeoJson.toGeoJson("<http://www.opengis.net/def/crs/EPSG/0/32631> POINT(1 2)"))
        .isNull();
    assertThat(WktGeoJson.toGeoJson("<http://example.org/crs> POINT(1 2)")).isNull();
    assertThat(WktGeoJson.toGeoJson("<urn:ogc:def:crs:EPSG::3812> POINT(1 2)")).isNull();
  }

  @Test
  void malformedLambertInputDegradesToNull() {
    assertThat(WktGeoJson.toGeoJson(LAMBERT72 + "POINT(one two)")).isNull();
    // A number that overflows to a non-finite double must not produce a wrong map.
    assertThat(WktGeoJson.toGeoJson(LAMBERT72 + "POINT(1e999 2)")).isNull();
    assertThat(WktGeoJson.toGeoJson(LAMBERT72 + "POINT Z (1 2 3)")).isNull();
    assertThat(WktGeoJson.toGeoJson(LAMBERT72 + "POINT EMPTY")).isNull();
    assertThat(WktGeoJson.toGeoJson("<> POINT(1 2)")).isNull();
  }

  @Test
  void unsupportedGeometryFormsDegradeToNull() {
    assertThat(WktGeoJson.toGeoJson("GEOMETRYCOLLECTION(POINT(1 2))")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT Z (1 2 3)")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT M (1 2 3)")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT ZM (1 2 3 4)")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT EMPTY")).isNull();
    assertThat(WktGeoJson.toGeoJson("POLYGON EMPTY")).isNull();
    assertThat(WktGeoJson.toGeoJson("LINESTRING EMPTY")).isNull();
    assertThat(WktGeoJson.toGeoJson("MULTIPOINT EMPTY")).isNull();
    assertThat(WktGeoJson.toGeoJson("MULTIPOLYGON EMPTY")).isNull();
  }

  @Test
  void malformedInputDegradesToNull() {
    assertThat(WktGeoJson.toGeoJson(null)).isNull();
    assertThat(WktGeoJson.toGeoJson("")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT(1)")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT(1 2")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT(1 2))")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT(1 2) extra")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT(1, 2)")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT(one two)")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT(1. 2)")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT(01 2)")).isNull();
    assertThat(WktGeoJson.toGeoJson("<http://example.org/crs POINT(1 2)")).isNull();
    assertThat(WktGeoJson.toGeoJson("POLYGON((1 2, 3 4)")).isNull();
    assertThat(WktGeoJson.toGeoJson("LINESTRING(1 2, 3)")).isNull();
    assertThat(WktGeoJson.toGeoJson("MULTIPOINT((1 2), 3)")).isNull();
    assertThat(WktGeoJson.toGeoJson("MULTIPOLYGON(((1 2, 3 4, 1 2))")).isNull();
  }

  @Test
  void aNonFiniteWgs84PositionDegradesToNull() {
    // Follow-up of feature 091 (ADR 0119): a valid JSON number can overflow to a non-finite
    // double (e.g. 1e999); emitted verbatim it would reach the GeoJSON and Leaflet as Infinity —
    // a silent wrong map — so it degrades, in every WGS84 prefix form, for either coordinate, and
    // on every geometry path through position().
    assertThat(WktGeoJson.toGeoJson("POINT(1e999 2)")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT(1 -1e999)")).isNull();
    assertThat(
            WktGeoJson.toGeoJson("<http://www.opengis.net/def/crs/OGC/1.3/CRS84> POINT(1e999 2)"))
        .isNull();
    assertThat(WktGeoJson.toGeoJson("<http://www.opengis.net/def/crs/EPSG/0/4326> POINT(1e999 2)"))
        .isNull();
    assertThat(WktGeoJson.toGeoJson("<urn:ogc:def:crs:OGC:1.3:CRS84> POINT(1e999 2)")).isNull();
    // Just past Double.MAX_VALUE (≈ 1.7976931348623157e308).
    assertThat(WktGeoJson.toGeoJson("POINT(1e309 2)")).isNull();
    // Every geometry path through position(): line, ring, multi-point (both WKT forms),
    // multi-line and multi-polygon.
    assertThat(WktGeoJson.toGeoJson("LINESTRING(1 2, 1e999 4)")).isNull();
    assertThat(WktGeoJson.toGeoJson("POLYGON((1 2, 3 4, 1e999 6, 1 2))")).isNull();
    assertThat(WktGeoJson.toGeoJson("MULTIPOINT(1 2, 1e999 4)")).isNull();
    assertThat(WktGeoJson.toGeoJson("MULTIPOINT((1 2), (1e999 4))")).isNull();
    assertThat(WktGeoJson.toGeoJson("MULTILINESTRING((1 2, 3 4), (1e999 6, 7 8))")).isNull();
    assertThat(WktGeoJson.toGeoJson("MULTIPOLYGON(((1 2, 3 4, 1e999 6, 1 2)))")).isNull();
  }

  @Test
  void nanAndInfinityTokensDegradeToNull() {
    // The JSON-number grammar admits no literal NaN/Infinity tokens — they are non-numeric and
    // degrade like any other invalid token; pinned here so that edge of the guard stays explicit.
    assertThat(WktGeoJson.toGeoJson("POINT(NaN 2)")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT(1 NaN)")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT(Infinity 2)")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT(1 -Infinity)")).isNull();
  }

  @Test
  void finiteBoundaryNumbersStillPassThroughVerbatim() {
    // The boundary of the guard: Double.MAX_VALUE stays finite and an underflowing exponent
    // underflows to 0.0, also finite — both pass through verbatim like any other valid JSON
    // number; only non-finite doubles degrade.
    assertThat(WktGeoJson.toGeoJson("POINT(1.7976931348623157e308 2)"))
        .isEqualTo("{\"type\":\"Point\",\"coordinates\":[1.7976931348623157e308,2]}");
    assertThat(WktGeoJson.toGeoJson("POINT(1e-999 2)"))
        .isEqualTo("{\"type\":\"Point\",\"coordinates\":[1e-999,2]}");
    assertThat(
            WktGeoJson.toGeoJson(
                "<http://www.opengis.net/def/crs/OGC/1.3/CRS84> POINT(-1.7976931348623157e308 -1e-999)"))
        .isEqualTo("{\"type\":\"Point\",\"coordinates\":[-1.7976931348623157e308,-1e-999]}");
  }

  @Test
  void aCoordinatePairLiteralNeverParsesAsWkt() {
    // Feature 091 (FR-HTML-07, second half, ADR 0119): the pair form and the WKT grammar are
    // disjoint lexical shapes — WKT requires a geometry keyword — so a CRS-tagged pair or a bare
    // pair degrades to null here and is parsed by CoordinatePairGeoJson instead.
    assertThat(
            WktGeoJson.toGeoJson("<http://www.opengis.net/def/crs/OGC/1.3/CRS84> 4.3517 50.8503"))
        .isNull();
    assertThat(WktGeoJson.toGeoJson("<http://www.opengis.net/def/crs/EPSG/0/31370> 148799 170699"))
        .isNull();
    assertThat(WktGeoJson.toGeoJson("4.3517 50.8503")).isNull();
  }
}
