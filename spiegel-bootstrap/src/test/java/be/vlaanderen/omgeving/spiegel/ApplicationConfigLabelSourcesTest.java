package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.CrossDomainExtractSnapshot;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.EntityTags;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import be.vlaanderen.omgeving.spiegel.config.TenantProperties;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;

/**
 * Feature 094, AC-2.5 amendment (product owner approval): the bootstrap maps the tenant's {@code
 * label-sources} properties to the web adapter's {@link TenantConfiguration.LabelSources} — the
 * vocabulary extracts in {@code files} and the EXPLICIT cross-domain extracts in the appended
 * {@code crossDomainFiles} component ({@code label-sources.cross-domain-files}), not a path
 * convention. Only the cross-domain component joins the configuration version and the entity tags;
 * vocabulary-only and absent configurations keep their exact legacy mapping (AC-3.1).
 *
 * <p>These tests bind through the <strong>real Spring {@link Binder}</strong> ({@code
 * spiegel.tenants.example.label-sources.cross-domain-files[0]}, …) into {@link SpiegelProperties},
 * then map through the real {@link ApplicationConfig#webAdapterConfiguration()} — not by
 * constructing the records directly, so the relaxed property binding of the appended component is
 * itself under test.
 */
class ApplicationConfigLabelSourcesTest {

  private static final String BOOT = "bootstrap-mapping-boot";
  private static final MediaType TURTLE = MediaType.parseMediaType("text/turtle");

  /** Binds the given environment and maps it to the single tenant's web-adapter configuration. */
  private static TenantConfiguration bindTenant(MockEnvironment environment) {
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    WebAdapterConfiguration configuration =
        new ApplicationConfig(properties).webAdapterConfiguration();
    assertThat(configuration.tenants()).hasSize(1);
    return configuration.tenants().get(0);
  }

  private static MockEnvironment baseEnvironment() {
    return new MockEnvironment()
        .withProperty("spiegel.tenants.example.base", "https://data.example.org")
        .withProperty("spiegel.tenants.example.match.host", "data.example.org");
  }

  @Test
  void crossDomainFilesBindAndMapThroughTheRealBinder() {
    TenantConfiguration tenant =
        bindTenant(
            baseEnvironment()
                .withProperty(
                    "spiegel.tenants.example.label-sources.files[0]", "vocabularies/dcterms.ttl")
                .withProperty(
                    "spiegel.tenants.example.label-sources.cross-domain-files[0]",
                    "labels/algemeen.ttl"));

    assertThat(tenant.labelSources().files()).containsExactly("vocabularies/dcterms.ttl");
    assertThat(tenant.labelSources().crossDomainFiles()).containsExactly("labels/algemeen.ttl");
  }

  @Test
  void vocabularyOnlyConfigurationBindsWithAnEmptyCrossDomainComponent() {
    // AC-3.1 legacy control: an existing vocabulary-only configuration binds exactly as before,
    // with an empty cross-domain component.
    TenantConfiguration tenant =
        bindTenant(
            baseEnvironment()
                .withProperty(
                    "spiegel.tenants.example.label-sources.files[0]", "vocabularies/dcterms.ttl"));

    assertThat(tenant.labelSources().files()).containsExactly("vocabularies/dcterms.ttl");
    assertThat(tenant.labelSources().crossDomainFiles()).isEmpty();
  }

  @Test
  void crossDomainOnlyConfigurationBinds() {
    TenantConfiguration tenant =
        bindTenant(
            baseEnvironment()
                .withProperty(
                    "spiegel.tenants.example.label-sources.cross-domain-files[0]",
                    "labels/algemeen.ttl"));

    assertThat(tenant.labelSources().files()).isEmpty();
    assertThat(tenant.labelSources().crossDomainFiles()).containsExactly("labels/algemeen.ttl");
  }

  @Test
  void noLabelSourcesBindsToTheLegacyEmptyValue() {
    // AC-3.1 legacy control: a tenant that configures no label sources maps to the empty value,
    // exactly as before.
    TenantConfiguration tenant = bindTenant(baseEnvironment());

    assertThat(tenant.labelSources().files()).isEmpty();
    assertThat(tenant.labelSources().crossDomainFiles()).isEmpty();
  }

  @Test
  void theAppendOnlyOrderOfBothComponentsIsPreservedThroughTheBinder() {
    // ADR 0122, decision 1: the configured order decides label priority, so the binder must not
    // sort or reorder either component; cross-domain files are appended after the vocabulary files.
    TenantConfiguration tenant =
        bindTenant(
            baseEnvironment()
                .withProperty(
                    "spiegel.tenants.example.label-sources.files[0]", "vocabularies/a.ttl")
                .withProperty(
                    "spiegel.tenants.example.label-sources.files[1]", "vocabularies/b.ttl")
                .withProperty(
                    "spiegel.tenants.example.label-sources.cross-domain-files[0]", "labels/x.ttl")
                .withProperty(
                    "spiegel.tenants.example.label-sources.cross-domain-files[1]", "labels/y.ttl"));

    assertThat(tenant.labelSources().files())
        .containsExactly("vocabularies/a.ttl", "vocabularies/b.ttl");
    assertThat(tenant.labelSources().crossDomainFiles())
        .containsExactly("labels/x.ttl", "labels/y.ttl");
  }

  @Test
  void theLegacyOneArgConstructorsDelegateToTheAppendedTwoArgForm() {
    // Review correction: the pre-appendage one-arg signatures keep working and mean "no
    // cross-domain component", so existing call sites and configurations are source- and
    // behaviour-compatible.
    TenantProperties.LabelSourcesProperties properties =
        new TenantProperties.LabelSourcesProperties(List.of("vocabularies/dcterms.ttl"));
    assertThat(properties.files()).containsExactly("vocabularies/dcterms.ttl");
    assertThat(properties.crossDomainFiles()).isEmpty();

    TenantConfiguration.LabelSources labelSources =
        new TenantConfiguration.LabelSources(List.of("vocabularies/dcterms.ttl"));
    assertThat(labelSources.files()).containsExactly("vocabularies/dcterms.ttl");
    assertThat(labelSources.crossDomainFiles()).isEmpty();
  }

  @Test
  void binderMappedCrossDomainConfigurationMovesTheEntityTag() {
    // Review turn 3 (scope precision): a REAL Binder -> ApplicationConfig -> snapshot -> EntityTags
    // path for spiegel.tenants.example.label-sources.cross-domain-files, not direct record
    // construction. This stops at the EntityTags computation — it does NOT invoke the registrar or
    // the handlers, so it is not end-to-end chain proof; that is EndpointRouteRegistrarChainTest.
    // The cross-domain extract is a fixed resource on the bootstrap test classpath.
    TenantConfiguration crossDomain =
        bindTenant(
            baseEnvironment()
                .withProperty(
                    "spiegel.tenants.example.label-sources.cross-domain-files[0]",
                    "cross-domain/ac25-extract.ttl"));
    TenantConfiguration legacy = bindTenant(baseEnvironment());

    CrossDomainExtractSnapshot crossSnapshot =
        CrossDomainExtractSnapshot.of(crossDomain.labelSources());
    CrossDomainExtractSnapshot legacySnapshot =
        CrossDomainExtractSnapshot.of(legacy.labelSources());

    // The real binder mapped the component, and the snapshot fingerprinted the extract bytes.
    assertThat(crossDomain.labelSources().crossDomainFiles())
        .containsExactly("cross-domain/ac25-extract.ttl");
    assertThat(crossSnapshot.isEmpty()).isFalse();
    assertThat(crossSnapshot.material())
        .contains("cross-domain-extract:cross-domain/ac25-extract.ttl=");
    // AC-3.1 control: the tenant without the component has an empty snapshot.
    assertThat(legacySnapshot.isEmpty()).isTrue();
    assertThat(legacySnapshot.material()).isEmpty();

    // The entity tag computed from the real mapped configuration moves with the cross-domain
    // component at the same fixed boot id (the boot id is held constant to isolate the
    // configuration bytes from the per-boot random id).
    DescriptionCache.CacheKey key =
        new DescriptionCache.CacheKey(
            "example",
            "example:/doc/{concept}/{id}",
            "https://data.example.org",
            "/id/organisatie",
            "42",
            "default",
            "public");
    String crossTag = new EntityTags(BOOT, crossDomain, crossSnapshot).weakTag(key, TURTLE);
    String legacyTag = new EntityTags(BOOT, legacy, legacySnapshot).weakTag(key, TURTLE);
    assertThat(crossTag).isNotEqualTo(legacyTag);
  }
}
