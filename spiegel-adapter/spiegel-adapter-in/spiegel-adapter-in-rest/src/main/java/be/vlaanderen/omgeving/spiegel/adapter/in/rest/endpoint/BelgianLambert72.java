package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

/**
 * Converts a position from Belgian Lambert 1972 (EPSG:31370) to WGS84 longitude/latitude (GeoJSON
 * axis order), for the map island of FR-HTML-07 phase 2 (feature 058).
 *
 * <p>The conversion follows the EPSG-registry pipeline that PROJ uses for EPSG:31370 → EPSG:4326:
 *
 * <ol>
 *   <li>the exact inverse of the Belgian Lambert 72 projection — Lambert Conic Conformal (2SP),
 *       EPSG:9802, with the Belgian variant's latitude of false origin 90° (which puts the false
 *       origin at the pole, so {@code r0 = 0}), standard parallels 51.1666672333333° and
 *       49.8333339°, false origin longitude 4.36748666666667°, false easting 150000.013 m, false
 *       northing 5400088.438 m, on the International 1924 ellipsoid (a = 6378388 m, 1/f = 297);
 *   <li>the 7-parameter Helmert datum transformation <strong>EPSG:15929 "BD72 to WGS 84
 *       (3)"</strong> (version "IGN-Bel 1m") between the geocentric coordinates: tx = −106.8686 m,
 *       ty = 52.2978 m, tz = −103.7239 m, rx = −0.3366″, ry = 0.457″, rz = −1.8422″, scale
 *       difference −1.2747 ppm, applied as {@code Xt = tx + M·(X + rz·Y − ry·Z)}, {@code Yt = ty +
 *       M·(−rz·X + Y + rx·Z)}, {@code Zt = tz + M·(ry·X − rx·Y + Z)} with {@code M = 1 −
 *       1.2747·10⁻⁶} — the matrix PROJ applies for this EPSG operation;
 *   <li>back to geographic coordinates on the WGS84 ellipsoid (a = 6378137 m, 1/f = 298.257223563).
 * </ol>
 *
 * <p><strong>Accuracy, stated honestly.</strong> EPSG states an accuracy of <strong>1 m</strong>
 * for EPSG:15929, over its area of use <strong>Belgium onshore</strong>; that datum-shift accuracy
 * dominates the end-to-end error of the conversion. The arithmetic itself is exact to
 * floating-point noise: this implementation reproduces PROJ 9.8.1's EPSG:31370 → EPSG:4326 pipeline
 * (pyproj 3.8) with a maximum deviation of 5.3·10⁻⁸ m over a Belgium-wide reference grid, and the
 * reference points of {@code WktGeoJsonTest} are PROJ outputs. Outside Belgium onshore the same
 * formulas still apply, but the 1 m statement no longer holds. A position that does not convert to
 * a finite coordinate returns {@code null}, so the caller degrades to the map viewer link only —
 * never a wrong map.
 */
final class BelgianLambert72 {

  /** International 1924 ellipsoid (the BD72 datum): semi-major axis and flattening. */
  private static final double INTL_A = 6378388.0;

  private static final double INTL_F = 1 / 297.0;
  private static final double INTL_E2 = 2 * INTL_F - INTL_F * INTL_F;
  private static final double INTL_E = Math.sqrt(INTL_E2);

  /** WGS84 ellipsoid. */
  private static final double WGS_A = 6378137.0;

  private static final double WGS_F = 1 / 298.257223563;
  private static final double WGS_E2 = 2 * WGS_F - WGS_F * WGS_F;

  /** Belgian Lambert 72 projection parameters (EPSG:31370). */
  private static final double LAT1 = Math.toRadians(51.1666672333333);

  private static final double LAT2 = Math.toRadians(49.8333339);
  private static final double LON0 = Math.toRadians(4.36748666666667);
  private static final double FALSE_EASTING = 150000.013;
  private static final double FALSE_NORTHING = 5400088.438;

  /** EPSG:15929 "BD72 to WGS 84 (3)" Helmert parameters. */
  private static final double TX = -106.8686;

  private static final double TY = 52.2978;
  private static final double TZ = -103.7239;
  private static final double RX = Math.toRadians(-0.3366 / 3600);
  private static final double RY = Math.toRadians(0.457 / 3600);
  private static final double RZ = Math.toRadians(-1.8422 / 3600);
  private static final double M = 1 - 1.2747e-6;

  /** The projection constants n and F of the Lambert Conic Conformal (2SP). */
  private static final double N;

  private static final double F;

  static {
    N =
        (Math.log(meridian(LAT1)) - Math.log(meridian(LAT2)))
            / (Math.log(t(LAT1)) - Math.log(t(LAT2)));
    F = meridian(LAT1) / (N * Math.pow(t(LAT1), N));
  }

  private BelgianLambert72() {}

  /** m(φ) = cos φ / √(1 − e² sin²φ), on the International 1924 ellipsoid. */
  private static double meridian(double phi) {
    double sin = Math.sin(phi);
    return Math.cos(phi) / Math.sqrt(1 - INTL_E2 * sin * sin);
  }

  /** t(φ) = tan(π/4 − φ/2) / ((1 − e sin φ)/(1 + e sin φ))^(e/2), on the International 1924. */
  private static double t(double phi) {
    double sin = Math.sin(phi);
    return Math.tan(Math.PI / 4 - phi / 2)
        / Math.pow((1 - INTL_E * sin) / (1 + INTL_E * sin), INTL_E / 2);
  }

  /**
   * The WGS84 longitude and latitude (degrees, GeoJSON axis order) of a Belgian Lambert 1972
   * position, or {@code null} when the input is not finite or the conversion does not produce a
   * finite coordinate.
   */
  static double[] toWgs84LonLat(double easting, double northing) {
    if (!Double.isFinite(easting) || !Double.isFinite(northing)) {
      return null;
    }
    // 1. Inverse Belgian Lambert 72. The latitude of false origin is 90°, so t0 = 0 and r0 = 0:
    //    E = FE + r sin θ, N = FN − r cos θ, with r = a·F·t^n and θ = n·(λ − λ0).
    double dx = easting - FALSE_EASTING;
    double dy = FALSE_NORTHING - northing;
    double r = Math.copySign(Math.hypot(dx, dy), N);
    double theta = Math.atan2(dx, dy);
    double t = Math.pow(r / (INTL_A * F), 1 / N);
    double phi = Math.PI / 2 - 2 * Math.atan(t);
    for (int i = 0; i < 15; i++) {
      double sin = Math.sin(phi);
      phi =
          Math.PI / 2
              - 2 * Math.atan(t * Math.pow((1 - INTL_E * sin) / (1 + INTL_E * sin), INTL_E / 2));
    }
    double lambda = LON0 + theta / N;
    // 2. Geographic → geocentric on the International 1924 ellipsoid (ellipsoidal height 0).
    double sinPhi = Math.sin(phi);
    double nu = INTL_A / Math.sqrt(1 - INTL_E2 * sinPhi * sinPhi);
    double x = nu * Math.cos(phi) * Math.cos(lambda);
    double y = nu * Math.cos(phi) * Math.sin(lambda);
    double z = nu * (1 - INTL_E2) * sinPhi;
    // 3. EPSG:15929 Helmert datum transformation, the matrix PROJ applies for this operation.
    double xt = TX + M * (x + RZ * y - RY * z);
    double yt = TY + M * (-RZ * x + y + RX * z);
    double zt = TZ + M * (RY * x - RX * y + z);
    // 4. Geocentric → geographic on the WGS84 ellipsoid (iterative).
    double lon = Math.atan2(yt, xt);
    double p = Math.hypot(xt, yt);
    double lat = Math.atan2(zt, p * (1 - WGS_E2));
    for (int i = 0; i < 15; i++) {
      double sin = Math.sin(lat);
      double n = WGS_A / Math.sqrt(1 - WGS_E2 * sin * sin);
      double h = p / Math.cos(lat) - n;
      lat = Math.atan2(zt, p * (1 - WGS_E2 * n / (n + h)));
    }
    double lonDeg = Math.toDegrees(lon);
    double latDeg = Math.toDegrees(lat);
    if (!Double.isFinite(lonDeg) || !Double.isFinite(latDeg)) {
      return null;
    }
    return new double[] {lonDeg, latDeg};
  }
}
