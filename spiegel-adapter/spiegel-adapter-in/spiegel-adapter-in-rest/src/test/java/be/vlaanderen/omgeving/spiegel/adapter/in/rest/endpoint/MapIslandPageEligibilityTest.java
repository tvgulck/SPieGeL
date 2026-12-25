package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.util.List;
import java.util.Map;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.RDFS;
import org.junit.jupiter.api.Test;

/**
 * Unit tests of the page-eligibility decision for the interactive map island of feature 053 (ADR
 * 0081, decisions 1 and 4, and the 2026-12-24 amendment, decision 3), at the {@link HtmlView} seam
 * itself:
 *
 * <ul>
 *   <li>The non-list invariant is enforced in the view, so no caller — including the legacy
 *       overloads that delegate with the island eligible — can produce an island model on a list
 *       page whose collection root carries a supported geometry.
 *   <li>Denying the island changes nothing except suppressing the island model: the view of an
 *       ineligible page is equal, key for key, to the view a tenant with the interactive map
 *       disabled would build (the byte-for-byte control at the model level).
 * </ul>
 *
 * <p>Approved reading (product decision, 2026-12-25, ADR 0081 amendment of 2026-12-25): an
 * allow-list, fail-closed template rule — only the ordinary document template may carry the island;
 * list pages, the shipped compact layout, every other shipped template and every tenant-supplied
 * custom template get no map model and no island CSP. A future explicit template-capability
 * contract may add templates later; it is deliberately not built now. The template allow-list
 * itself is decided in the document endpoint; these tests pin the view-level guarantees around it.
 */
class MapIslandPageEligibilityTest {

  private static final String ROOT = "https://data.example.org/id/organisatie/42";
  private static final String DOCUMENT = "https://data.example.org/doc/organisatie/42";
  private static final String WKT_DATATYPE = "http://www.opengis.net/ont/geosparql#wktLiteral";
  private static final String AS_WKT = "http://www.opengis.net/ont/geosparql#asWKT";
  private static final String HYDRA_COLLECTION = "http://www.w3.org/ns/hydra/core#Collection";
  private static final String VIEWER = "https://viewer.example.org/map?uri={uri}&wkt={wkt}";
  private static final String TILE_HOST = "https://tile.openstreetmap.org";

  /** Map settings with the interactive map enabled resp. disabled, everything else equal. */
  private static TenantConfiguration.MapSettings mapSettings(boolean interactiveEnabled) {
    return new TenantConfiguration.MapSettings(
        VIEWER, List.of(), TILE_HOST, null, interactiveEnabled, null);
  }

  /**
   * A model whose root carries a label and a supported {@code POINT} geometry — as a plain
   * description page, or as a list page (the root typed {@code hydra:Collection}) when {@code
   * listPage} is true.
   */
  private static Model geometryModel(boolean listPage) {
    Model model = ModelFactory.createDefaultModel();
    Resource root = model.createResource(ROOT);
    root.addProperty(RDFS.label, model.createLiteral("Organisatie 42"));
    root.addProperty(
        model.createProperty(AS_WKT), model.createTypedLiteral("POINT(1 2)", WKT_DATATYPE));
    if (listPage) {
      root.addProperty(RDF.type, model.createResource(HYDRA_COLLECTION));
    }
    return model;
  }

  /** The view of the full overload, with the given island eligibility. */
  private static Map<String, Object> viewOf(
      Model model, TenantConfiguration.MapSettings mapSettings, boolean mapIslandEligible) {
    return HtmlView.of(
        model,
        ROOT,
        DOCUMENT,
        null,
        List.of("nl"),
        "nl",
        List.of(),
        null,
        Map.of(),
        VocabularyLabels.empty(),
        TenantConfiguration.RenderRules.EMPTY,
        mapSettings,
        TenantConfiguration.WithdrawnStatus.EMPTY,
        null,
        mapIslandEligible);
  }

  /** The view of the legacy overload (the signature older callers use), island eligible. */
  private static Map<String, Object> legacyViewOf(
      Model model, TenantConfiguration.MapSettings mapSettings) {
    return HtmlView.of(
        model,
        ROOT,
        DOCUMENT,
        null,
        List.of("nl"),
        "nl",
        List.of(),
        null,
        Map.of(),
        VocabularyLabels.empty(),
        TenantConfiguration.RenderRules.EMPTY,
        mapSettings,
        TenantConfiguration.WithdrawnStatus.EMPTY,
        null);
  }

  @Test
  void aListPageNeverCarriesAnIslandEvenWhenTheCallerKeepsTheIslandEligible() {
    // The non-list invariant is enforced in HtmlView itself: a list model whose collection root
    // carries a supported geometry produces no island model, whatever the eligibility.
    Map<String, Object> view = viewOf(geometryModel(true), mapSettings(true), true);
    assertThat(view.get("isList")).isEqualTo(true);
    assertThat(view.get("mapGeoJson")).isNull();
    assertThat(view.get("mapLibraryUrl")).isNull();
    assertThat(view.get("mapTileUrl")).isNull();
    assertThat(view.get("mapStylesheetUrl")).isNull();
  }

  @Test
  void theLegacyOverloadCannotBypassTheNonListInvariant() {
    // Older callers use the legacy signature, which delegates with the island eligible: the
    // invariant must hold for them too.
    Map<String, Object> view = legacyViewOf(geometryModel(true), mapSettings(true));
    assertThat(view.get("isList")).isEqualTo(true);
    assertThat(view.get("mapGeoJson")).isNull();
    assertThat(view.get("mapLibraryUrl")).isNull();
    assertThat(view.get("mapStylesheetUrl")).isNull();
  }

  @Test
  void aDescriptionPageWithASupportedGeometryKeepsTheIslandWhenEligible() {
    // Control: the same geometry on a non-list page with the island eligible does produce the
    // island model — on a list page it is the non-list invariant that suppresses it.
    Map<String, Object> view = viewOf(geometryModel(false), mapSettings(true), true);
    assertThat(view.get("isList")).isEqualTo(false);
    assertThat(view.get("mapGeoJson")).isNotNull();
    assertThat(view.get("mapLibraryUrl")).isNotNull();
    assertThat(view.get("mapTileUrl")).isNotNull();
    assertThat(view.get("mapStylesheetUrl")).isNotNull();
  }

  @Test
  void anIneligiblePageBuildsExactlyTheViewOfADisabledTenant() {
    // Byte-for-byte control at the model level: denying the island (eligible false, interactive
    // map enabled) changes nothing except suppressing the island model — the view is equal, key
    // for key, to the view of a tenant with the interactive map disabled.
    Model model = geometryModel(false);
    Map<String, Object> denied = viewOf(model, mapSettings(true), false);
    Map<String, Object> disabled = viewOf(model, mapSettings(false), true);
    assertThat(denied.get("mapGeoJson")).isNull();
    assertThat(denied).isEqualTo(disabled);
  }

  @Test
  void aListPageBuildsExactlyTheViewOfADisabledTenantEvenWhenEligible() {
    // The same byte-for-byte control for the non-list invariant: a list model with the island
    // eligible builds the very view a disabled tenant would build.
    Model model = geometryModel(true);
    Map<String, Object> listView = viewOf(model, mapSettings(true), true);
    Map<String, Object> disabled = viewOf(model, mapSettings(false), true);
    assertThat(listView.get("mapGeoJson")).isNull();
    assertThat(listView).isEqualTo(disabled);
  }
}
