package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.util.List;
import java.util.Map;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.RDFS;
import org.junit.jupiter.api.Test;

/**
 * Feature 068 (FR-URI-09, phase 3, ADR 0096), view level: the new {@link HtmlView} overloads that
 * wire the tenant's withdrawn-status settings into the views that kept {@code
 * WithdrawnStatus.EMPTY} in phase 2 (the dataset description and the SPARQL result pages call the
 * map-viewer-link overload), and the successor-URL mapping of the full overload. The end-to-end
 * wiring is pinned by {@link WithdrawnPhase3IntegrationTest}; these tests pin the view contract
 * itself, including that the overloads that do not wire the feature keep the banner {@code null}
 * (byte-identical rendering) and that a successor that matches no template keeps its raw URI.
 *
 * <p>Feature 078 (ADR 0106) ships the nl interface-texts bundle: the views below that hardcode
 * {@code pageLang} {@code "nl"} resolve the Dutch words on purpose, while the {@code statusBanner}
 * overloads called without an {@link InterfaceTexts} keep the base bundle's words, as before.
 */
class HtmlViewStatusBannerTest {

  private static final String BASE = "https://data.example.org";
  private static final String ROOT = BASE + "/id/organisatie/43";
  private static final String SUCCESSOR = BASE + "/id/organisatie/44";
  private static final String OWL_DEPRECATED = "http://www.w3.org/2002/07/owl#deprecated";
  private static final String DCT_IS_REPLACED_BY = "http://purl.org/dc/terms/isReplacedBy";

  private static final Map<String, String> PREFIXES =
      Map.of(
          "owl", "http://www.w3.org/2002/07/owl#",
          "adms", "http://www.w3.org/ns/adms#",
          "prov", "http://www.w3.org/ns/prov#",
          "dct", "http://purl.org/dc/terms/");

  /** A description graph with a status triple and a successor triple on the root resource. */
  private static Model withdrawnModel() {
    Model model = ModelFactory.createDefaultModel();
    Resource root = model.createResource(ROOT);
    root.addProperty(RDFS.label, model.createLiteral("Organisatie 43", "nl"));
    root.addProperty(model.createProperty(OWL_DEPRECATED), model.createTypedLiteral(true));
    root.addProperty(model.createProperty(DCT_IS_REPLACED_BY), model.createResource(SUCCESSOR));
    model
        .createResource(SUCCESSOR)
        .addProperty(RDFS.label, model.createLiteral("Organisatie 44", "nl"));
    return model;
  }

  @Test
  @SuppressWarnings("unchecked")
  void theMapViewerLinkOverloadComputesTheBannerWhenAStatusTripleIsPresent() {
    // The overload the dataset description and the SPARQL result pages call since phase 3.
    Map<String, Object> view =
        HtmlView.of(
            withdrawnModel(),
            ROOT,
            ROOT,
            null,
            List.of("nl", "en"),
            "nl",
            List.of(),
            null,
            PREFIXES,
            VocabularyLabels.empty(),
            TenantConfiguration.RenderRules.EMPTY,
            "https://maps.example.org/{uri}",
            List.of(),
            TenantConfiguration.WithdrawnStatus.DEFAULT);
    Map<String, Object> banner = (Map<String, Object>) view.get("statusBanner");
    assertThat(banner).isNotNull();
    List<Map<String, Object>> statuses = (List<Map<String, Object>>) banner.get("statuses");
    assertThat(statuses).hasSize(1);
    // owl:deprecated true renders through the shipped boolean rule of feature 031, in the interface
    // texts of the page language: the view hardcodes pageLang "nl", and feature 078 (ADR 0106)
    // ships the nl bundle, so the word is the Dutch "ja" on purpose.
    assertThat(statuses.get(0).get("text")).isEqualTo("ja");
    // The banner's own labels follow the page language too; "Status:" is identical in Dutch.
    assertThat(banner.get("statusLabel")).isEqualTo("Status:");
    assertThat(banner.get("successorLabel")).isEqualTo("Opvolger:");
    Map<String, Object> successor = (Map<String, Object>) banner.get("successor");
    assertThat(successor.get("text")).isEqualTo("Organisatie 44");
    // No successor-URL mapping on this overload: these pages have no document endpoint whose
    // templates could map it, so the raw successor URI is kept.
    assertThat(successor.get("link")).isEqualTo(SUCCESSOR);
  }

  @Test
  void theMapViewerLinkOverloadKeepsTheBannerNullWhenTheFeatureIsNotWired() {
    // WithdrawnStatus.EMPTY — the phase 2 behaviour — and the previous overload, which delegates
    // with EMPTY: both keep the banner null even when the description carries a status triple.
    Map<String, Object> empty =
        HtmlView.of(
            withdrawnModel(),
            ROOT,
            ROOT,
            null,
            List.of("nl", "en"),
            "nl",
            List.of(),
            null,
            PREFIXES,
            VocabularyLabels.empty(),
            TenantConfiguration.RenderRules.EMPTY,
            "https://maps.example.org/{uri}",
            List.of(),
            TenantConfiguration.WithdrawnStatus.EMPTY);
    assertThat(empty.get("statusBanner")).isNull();
    Map<String, Object> previous =
        HtmlView.of(
            withdrawnModel(),
            ROOT,
            ROOT,
            null,
            List.of("nl", "en"),
            "nl",
            List.of(),
            null,
            PREFIXES,
            VocabularyLabels.empty(),
            TenantConfiguration.RenderRules.EMPTY,
            "https://maps.example.org/{uri}",
            List.of());
    assertThat(previous.get("statusBanner")).isNull();
  }

  @Test
  @SuppressWarnings("unchecked")
  void theFullOverloadMapsTheSuccessorLinkThroughTheGivenMapper() {
    Map<String, Object> view =
        HtmlView.of(
            withdrawnModel(),
            ROOT,
            ROOT,
            null,
            List.of("nl", "en"),
            "nl",
            List.of(),
            null,
            PREFIXES,
            VocabularyLabels.empty(),
            TenantConfiguration.RenderRules.EMPTY,
            TenantConfiguration.MapSettings.EMPTY,
            TenantConfiguration.WithdrawnStatus.DEFAULT,
            uri -> BASE + "/doc/organisatie/44");
    Map<String, Object> banner = (Map<String, Object>) view.get("statusBanner");
    Map<String, Object> successor = (Map<String, Object>) banner.get("successor");
    assertThat(successor.get("link")).isEqualTo(BASE + "/doc/organisatie/44");
  }

  @Test
  @SuppressWarnings("unchecked")
  void aMapperThatReturnsNullOrAMapperThatIsAbsentKeepsTheRawSuccessorUri() {
    // A successor that matches no template keeps its own URI, like a move's Location (ADR 0038);
    // the document handler's mapper returns the URI itself in that case, and a mapper that returns
    // null must not blank the link either.
    Map<String, Object> unmapped =
        HtmlView.of(
            withdrawnModel(),
            ROOT,
            ROOT,
            null,
            List.of("nl", "en"),
            "nl",
            List.of(),
            null,
            PREFIXES,
            VocabularyLabels.empty(),
            TenantConfiguration.RenderRules.EMPTY,
            TenantConfiguration.MapSettings.EMPTY,
            TenantConfiguration.WithdrawnStatus.DEFAULT,
            uri -> null);
    Map<String, Object> banner = (Map<String, Object>) unmapped.get("statusBanner");
    assertThat(((Map<String, Object>) banner.get("successor")).get("link")).isEqualTo(SUCCESSOR);
    Map<String, Object> absent =
        HtmlView.of(
            withdrawnModel(),
            ROOT,
            ROOT,
            null,
            List.of("nl", "en"),
            "nl",
            List.of(),
            null,
            PREFIXES,
            VocabularyLabels.empty(),
            TenantConfiguration.RenderRules.EMPTY,
            TenantConfiguration.MapSettings.EMPTY,
            TenantConfiguration.WithdrawnStatus.DEFAULT,
            null);
    banner = (Map<String, Object>) absent.get("statusBanner");
    assertThat(((Map<String, Object>) banner.get("successor")).get("link")).isEqualTo(SUCCESSOR);
  }

  @Test
  @SuppressWarnings("unchecked")
  void theBannerIsComputedPerSubjectForTheFragmentsBlock() {
    Model model = withdrawnModel();
    Resource fragment = model.createResource(ROOT + "#old");
    fragment.addProperty(RDFS.label, model.createLiteral("Oude term", "nl"));
    fragment.addProperty(model.createProperty(OWL_DEPRECATED), model.createTypedLiteral(true));
    fragment.addProperty(
        model.createProperty(DCT_IS_REPLACED_BY), model.createResource(ROOT + "#term1"));
    model
        .createResource(ROOT + "#term1")
        .addProperty(RDFS.label, model.createLiteral("Term een", "nl"));
    Map<String, Object> banner =
        HtmlView.statusBanner(
            model,
            fragment,
            List.of("nl", "en"),
            VocabularyLabels.empty(),
            PREFIXES,
            TenantConfiguration.RenderRules.EMPTY,
            TenantConfiguration.WithdrawnStatus.DEFAULT,
            uri -> BASE + "/ns/co#term1");
    assertThat(banner).isNotNull();
    assertThat(((List<Map<String, Object>>) banner.get("statuses")).get(0).get("text"))
        .isEqualTo("yes");
    Map<String, Object> successor = (Map<String, Object>) banner.get("successor");
    assertThat(successor.get("text")).isEqualTo("Term een");
    assertThat(successor.get("link")).isEqualTo(BASE + "/ns/co#term1");
    // A term without a status triple gets no banner — the template renders nothing extra.
    assertThat(
            HtmlView.statusBanner(
                model,
                model.createResource(ROOT + "#term1"),
                List.of("nl", "en"),
                VocabularyLabels.empty(),
                PREFIXES,
                TenantConfiguration.RenderRules.EMPTY,
                TenantConfiguration.WithdrawnStatus.DEFAULT,
                null))
        .isNull();
    // A successor triple without a status triple shows no banner either: the successor lives
    // inside the banner, as on the document page (ADR 0088).
    Resource moved = model.createResource(ROOT + "#moved");
    moved.addProperty(
        model.createProperty(DCT_IS_REPLACED_BY), model.createResource(ROOT + "#term1"));
    assertThat(
            HtmlView.statusBanner(
                model,
                moved,
                List.of("nl", "en"),
                VocabularyLabels.empty(),
                PREFIXES,
                TenantConfiguration.RenderRules.EMPTY,
                TenantConfiguration.WithdrawnStatus.DEFAULT,
                null))
        .isNull();
  }
}
