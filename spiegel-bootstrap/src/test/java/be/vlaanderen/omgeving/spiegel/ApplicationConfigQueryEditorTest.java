package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import be.vlaanderen.omgeving.spiegel.config.TenantProperties;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Feature 052 (FR-HTML-08, ADR 0025, phase 3) and feature 055 (phase 4, ADR 0083): the bootstrap
 * maps the tenant's {@code query-editor} properties to the web adapter's {@link
 * TenantConfiguration.QueryEditor} — disabled with the pinned default Comunica version when the
 * tenant configures none, the configured values when it does, the default pin when it omits the
 * version, the self-hosted {@code script-url} when it configures one — and an invalid version or
 * script URL fails the boot at the mapping.
 */
class ApplicationConfigQueryEditorTest {

  /** A tenant with only its base and the given query-editor properties. */
  private static TenantProperties tenantWith(TenantProperties.QueryEditorProperties queryEditor) {
    return new TenantProperties(
        URI.create("https://data.example.org"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        queryEditor,
        null,
        null);
  }

  private static TenantConfiguration.QueryEditor map(TenantProperties tenant) {
    SpiegelProperties properties =
        new SpiegelProperties(Map.of(), Map.of("example", tenant), List.of(), null, null);
    WebAdapterConfiguration configuration =
        new ApplicationConfig(properties).webAdapterConfiguration();
    return configuration.tenants().get(0).queryEditor();
  }

  @Test
  void queryEditorIsDisabledWithTheDefaultPinWhenNotConfigured() {
    TenantConfiguration.QueryEditor queryEditor = map(tenantWith(null));
    assertThat(queryEditor.enabled()).isFalse();
    assertThat(queryEditor.comunicaVersion())
        .isEqualTo(TenantConfiguration.QueryEditor.DEFAULT_COMMUNICA_VERSION);
  }

  @Test
  void queryEditorMapsTheConfiguredValues() {
    TenantConfiguration.QueryEditor queryEditor =
        map(tenantWith(new TenantProperties.QueryEditorProperties(true, "4.1.0", null)));
    assertThat(queryEditor.enabled()).isTrue();
    assertThat(queryEditor.comunicaVersion()).isEqualTo("4.1.0");
    assertThat(queryEditor.scriptUrl()).isNull();
    assertThat(queryEditor.comunicaScriptUrl())
        .isEqualTo(
            "https://rdf.js.org/comunica-browser/versions/v4.1.0/engines/query-sparql/comunica-browser.js");
  }

  @Test
  void queryEditorAppliesTheDefaultPinWhenTheVersionIsOmitted() {
    TenantConfiguration.QueryEditor queryEditor =
        map(tenantWith(new TenantProperties.QueryEditorProperties(true, null, null)));
    assertThat(queryEditor.enabled()).isTrue();
    assertThat(queryEditor.comunicaVersion())
        .isEqualTo(TenantConfiguration.QueryEditor.DEFAULT_COMMUNICA_VERSION);
  }

  @Test
  void queryEditorMapsTheSelfHostedScriptUrl() {
    TenantConfiguration.QueryEditor queryEditor =
        map(
            tenantWith(
                new TenantProperties.QueryEditorProperties(
                    true, null, "https://cdn.example.org/comunica/comunica-browser.js")));
    assertThat(queryEditor.enabled()).isTrue();
    assertThat(queryEditor.scriptUrl())
        .isEqualTo("https://cdn.example.org/comunica/comunica-browser.js");
    // the override replaces the pinned CDN URL exactly
    assertThat(queryEditor.comunicaScriptUrl())
        .isEqualTo("https://cdn.example.org/comunica/comunica-browser.js");
  }

  @Test
  void anInvalidCommunicaVersionFailsTheBoot() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                map(tenantWith(new TenantProperties.QueryEditorProperties(true, "latest", null))));
  }

  @Test
  void anInvalidScriptUrlFailsTheBoot() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                map(
                    tenantWith(
                        new TenantProperties.QueryEditorProperties(
                            true, null, "ftp://cdn.example.org/comunica-browser.js"))));
  }
}
