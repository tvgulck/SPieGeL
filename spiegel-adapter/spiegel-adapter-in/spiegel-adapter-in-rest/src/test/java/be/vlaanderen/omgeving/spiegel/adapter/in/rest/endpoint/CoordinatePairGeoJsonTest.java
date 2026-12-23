package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Feature 091 (FR-HTML-07, second half, ADR 0119): the CRS-tagged coordinate-pair lexical form — a
 * mandatory GeoSPARQL-style CRS prefix {@code <IRI>} followed by exactly two whitespace-separated
 * JSON numbers and nothing else — is parsed into a GeoJSON {@code Point} for the interactive map
 * island. WGS84 ({@code CRS84}, {@code EPSG:4326}) passes finite coordinates through verbatim as
 * longitude/latitude as written — a valid JSON number that overflows to a non-finite double (e.g.
 * {@code 1e999}) degrades, so no Infinity ever reaches the GeoJSON and Leaflet — Belgian Lambert
 * 1972 ({@code EPSG:31370}) is converted to WGS84 with the documented EPSG:15929 transformation
 * (stated accuracy 1 m, Belgium onshore; verified here against PROJ reference points within
 * 0.000001° ≈ 0.1 mm), and every ambiguous or invalid form — a bare pair without prefix, a blank or
 * unsupported CRS, a wrong arity, non-numeric tokens, {@code EMPTY}, a comma separator, a
 * non-finite number in either mode — degrades to {@code null}, so the page falls back to the map
 * viewer link of feature 032 only — never a wrong map.
 */
class CoordinatePairGeoJsonTest {

  private static final String CRS84 = "<http://www.opengis.net/def/crs/OGC/1.3/CRS84> ";
  private static final String EPSG4326 = "<http://www.opengis.net/def/crs/EPSG/0/4326> ";
  private static final String LAMBERT72 = "<http://www.opengis.net/def/crs/EPSG/0/31370> ";

  // Reference points computed with PROJ 9.8.1 (pyproj 3.8): the EPSG:31370 → EPSG:4326
  // best-available pipeline (inverse Belgian Lambert 72 + EPSG:15929 "BD72 to WGS 84 (3)"), the
  // same references WktGeoJsonTest verifies against.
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

  /** The single GeoJSON position {@code [lon,lat]} of an emitted Point. */
  private static final Pattern POSITION =
      Pattern.compile("\\[(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?)\\]");

  /** The one position of an emitted GeoJSON Point, as a {@code [lon, lat]} pair. */
  private static double[] positionOf(String geoJson) {
    Matcher matcher = POSITION.matcher(geoJson);
    assertThat(matcher.find()).as("the GeoJSON position of %s", geoJson).isTrue();
    return new double[] {
      Double.parseDouble(matcher.group(1)), Double.parseDouble(matcher.group(2))
    };
  }

  @Test
  void theCrs84PrefixPassesTheCoordinatesThroughVerbatim() {
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "4.3517 50.8503"))
        .isEqualTo("{\"type\":\"Point\",\"coordinates\":[4.3517,50.8503]}");
  }

  @Test
  void theEpsg4326PrefixPassesTheCoordinatesThroughVerbatim() {
    assertThat(CoordinatePairGeoJson.toGeoJson(EPSG4326 + "4.3517 50.8503"))
        .isEqualTo("{\"type\":\"Point\",\"coordinates\":[4.3517,50.8503]}");
  }

  @Test
  void theUrnCrs84FormPassesTheCoordinatesThroughVerbatim() {
    assertThat(CoordinatePairGeoJson.toGeoJson("<urn:ogc:def:crs:OGC:1.3:CRS84> 4.3517 50.8503"))
        .isEqualTo("{\"type\":\"Point\",\"coordinates\":[4.3517,50.8503]}");
  }

  @Test
  void jsonNumbersPassThroughVerbatim() {
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "-1.5 2e1"))
        .isEqualTo("{\"type\":\"Point\",\"coordinates\":[-1.5,2e1]}");
  }

  @Test
  void lambertPairConvertsToWgs84WithinTheStatedAccuracy() {
    // Grand Place, Brussels: Lambert 72 (148799.082, 170699.688) → WGS84, reference PROJ 9.8.1.
    String geoJson = CoordinatePairGeoJson.toGeoJson(LAMBERT72 + "148799.082 170699.688");
    assertThat(geoJson).startsWith("{\"type\":\"Point\",\"coordinates\":[");
    double[] position = positionOf(geoJson);
    assertThat(position[0]).isCloseTo(GRAND_PLACE[0], within(TOLERANCE_DEGREES));
    assertThat(position[1]).isCloseTo(GRAND_PLACE[1], within(TOLERANCE_DEGREES));
  }

  @Test
  void lambertAtomiumPairConvertsWithinTheStatedAccuracy() {
    // The Atomium, Brussels: Lambert 72 (147963.056, 176061.78). Reference PROJ 9.8.1.
    String geoJson = CoordinatePairGeoJson.toGeoJson(LAMBERT72 + "147963.056 176061.78");
    assertThat(geoJson).startsWith("{\"type\":\"Point\",\"coordinates\":[");
    double[] position = positionOf(geoJson);
    assertThat(position[0]).isCloseTo(ATOMIUM[0], within(TOLERANCE_DEGREES));
    assertThat(position[1]).isCloseTo(ATOMIUM[1], within(TOLERANCE_DEGREES));
  }

  @Test
  void lambertArlonPairConvertsWithinTheStatedAccuracy() {
    // Arlon: the conversion holds nationwide, not only around Brussels. Reference PROJ 9.8.1.
    String geoJson = CoordinatePairGeoJson.toGeoJson(LAMBERT72 + "254729.735 42285.201");
    assertThat(geoJson).startsWith("{\"type\":\"Point\",\"coordinates\":[");
    double[] position = positionOf(geoJson);
    assertThat(position[0]).isCloseTo(ARLON[0], within(TOLERANCE_DEGREES));
    assertThat(position[1]).isCloseTo(ARLON[1], within(TOLERANCE_DEGREES));
  }

  @Test
  void theUrnLambertFormIsRecognisedByItsLastSegment() {
    String geoJson =
        CoordinatePairGeoJson.toGeoJson("<urn:ogc:def:crs:EPSG::31370> 148799.082 170699.688");
    assertThat(geoJson).startsWith("{\"type\":\"Point\",\"coordinates\":[");
    double[] position = positionOf(geoJson);
    assertThat(position[0]).isCloseTo(GRAND_PLACE[0], within(TOLERANCE_DEGREES));
    assertThat(position[1]).isCloseTo(GRAND_PLACE[1], within(TOLERANCE_DEGREES));
  }

  @Test
  void aBarePairWithoutCrsPrefixDegradesToNull() {
    // Ambiguous — no declared CRS, no axis order; SPieGeL does not guess.
    assertThat(CoordinatePairGeoJson.toGeoJson("4.3517 50.8503")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson("148799 170699")).isNull();
  }

  @Test
  void aBlankOrUnclosedPrefixDegradesToNull() {
    assertThat(CoordinatePairGeoJson.toGeoJson("<> 4.3517 50.8503")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson("<   > 4.3517 50.8503")).isNull();
    assertThat(
            CoordinatePairGeoJson.toGeoJson(
                "<http://www.opengis.net/def/crs/OGC/1.3/CRS84 4.3517 50.8503"))
        .isNull();
  }

  @Test
  void anUnsupportedCrsDegradesToNull() {
    // Belgian Lambert 2008 (EPSG:3812), UTM 31N (EPSG:32631) and any other CRS: never a wrong map.
    assertThat(
            CoordinatePairGeoJson.toGeoJson(
                "<http://www.opengis.net/def/crs/EPSG/0/3812> 150000 170000"))
        .isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson("<http://www.opengis.net/def/crs/EPSG/0/32631> 1 2"))
        .isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson("<http://example.org/crs> 1 2")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson("<urn:ogc:def:crs:EPSG::3812> 1 2")).isNull();
  }

  @Test
  void aWrongArityDegradesToNull() {
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "4.3517")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "4.3517 50.8503 7")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84.trim())).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "   ")).isNull();
  }

  @Test
  void nonNumericTokensDegradeToNull() {
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "one two")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "EMPTY")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "4.3517 EMPTY")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "4.3517 50.8503 extra")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "01 2")).isNull();
  }

  @Test
  void aCommaSeparatedPairDegradesToNull() {
    // Whitespace-only, mirroring WKT position syntax (ADR 0119, open choice 2: recommended).
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "4.3517, 50.8503")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "4.3517,50.8503")).isNull();
  }

  @Test
  void aNonFiniteLambertPositionDegradesToNull() {
    // A number that overflows to a non-finite double must not produce a wrong map.
    assertThat(CoordinatePairGeoJson.toGeoJson(LAMBERT72 + "1e999 170699.688")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(LAMBERT72 + "148799.082 1e999")).isNull();
  }

  @Test
  void aNonFiniteWgs84NumberDegradesToNull() {
    // A valid JSON number can still overflow to a non-finite double: emitted verbatim it would
    // reach the GeoJSON and Leaflet as Infinity — a silent wrong map — so it degrades, in both
    // WGS84 prefix forms and for either coordinate.
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "1e999 50.8503")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "4.3517 -1e999")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(EPSG4326 + "1e999 50.8503")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(EPSG4326 + "-1e999 -1e999")).isNull();
    // Just past Double.MAX_VALUE (≈ 1.7976931348623157e308).
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "1e309 50.8503")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson("<urn:ogc:def:crs:OGC:1.3:CRS84> 1e999 50.8503"))
        .isNull();
  }

  @Test
  void nanAndInfinityTokensDegradeToNull() {
    // The JSON-number grammar admits no literal NaN/Infinity tokens — they are non-numeric and
    // degrade like any other invalid token; pinned here so that edge of the guard stays explicit.
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "NaN 50.8503")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "4.3517 NaN")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "Infinity 50.8503")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "-Infinity 50.8503")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(EPSG4326 + "4.3517 Infinity")).isNull();
  }

  @Test
  void finiteBoundaryNumbersStillPassThroughVerbatim() {
    // The boundary of the guard: Double.MAX_VALUE stays finite and an underflowing exponent
    // underflows to 0.0, also finite — both pass through verbatim like any other valid JSON
    // number; only non-finite doubles degrade.
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "1.7976931348623157e308 50.8503"))
        .isEqualTo("{\"type\":\"Point\",\"coordinates\":[1.7976931348623157e308,50.8503]}");
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "1e-999 50.8503"))
        .isEqualTo("{\"type\":\"Point\",\"coordinates\":[1e-999,50.8503]}");
    assertThat(CoordinatePairGeoJson.toGeoJson(EPSG4326 + "-1.7976931348623157e308 -1e-999"))
        .isEqualTo("{\"type\":\"Point\",\"coordinates\":[-1.7976931348623157e308,-1e-999]}");
  }

  @Test
  void nullEmptyAndBlankInputDegradeToNull() {
    assertThat(CoordinatePairGeoJson.toGeoJson(null)).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson("")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson("   ")).isNull();
  }

  @Test
  void aWktLiteralNeverTakesThePairPath() {
    // The shapes are disjoint: WKT requires a geometry keyword, the pair form two bare numbers.
    assertThat(CoordinatePairGeoJson.toGeoJson("POINT(1 2)")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(CRS84 + "POINT(1 2)")).isNull();
    assertThat(CoordinatePairGeoJson.toGeoJson(LAMBERT72 + "POINT(148799.082 170699.688)"))
        .isNull();
  }
}
