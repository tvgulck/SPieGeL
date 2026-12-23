package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Feature 053 (FR-HTML-06, phase 1): the WKT lexical form of a geometry literal is parsed into a
 * GeoJSON geometry object for the interactive map island — {@code POINT} and {@code POLYGON} in
 * phase 1, with an optional CRS prefix that is stripped without being interpreted — and every
 * unsupported or malformed form degrades to {@code null}, so the page falls back to the map viewer
 * link of feature 032 only.
 */
class WktGeoJsonTest {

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
  void theCrsPrefixIsStrippedWithoutBeingInterpreted() {
    assertThat(WktGeoJson.toGeoJson("<http://www.opengis.net/def/crs/OGC/1.3/CRS84> POINT(1 2)"))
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
  void unsupportedGeometryFormsDegradeToNull() {
    assertThat(WktGeoJson.toGeoJson("LINESTRING(1 2, 3 4)")).isNull();
    assertThat(WktGeoJson.toGeoJson("MULTIPOINT((1 2))")).isNull();
    assertThat(WktGeoJson.toGeoJson("MULTILINESTRING((1 2, 3 4))")).isNull();
    assertThat(WktGeoJson.toGeoJson("MULTIPOLYGON(((1 2, 3 4, 1 2)))")).isNull();
    assertThat(WktGeoJson.toGeoJson("GEOMETRYCOLLECTION(POINT(1 2))")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT Z (1 2 3)")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT M (1 2 3)")).isNull();
    assertThat(WktGeoJson.toGeoJson("POINT EMPTY")).isNull();
    assertThat(WktGeoJson.toGeoJson("POLYGON EMPTY")).isNull();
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
  }
}
