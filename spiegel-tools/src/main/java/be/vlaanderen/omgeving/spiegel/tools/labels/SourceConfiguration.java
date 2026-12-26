package be.vlaanderen.omgeving.spiegel.tools.labels;

import be.vlaanderen.omgeving.spiegel.config.ConfigurationValidator;
import be.vlaanderen.omgeving.spiegel.config.DataSourceProperties;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;

/**
 * The reviewed data-source configuration ({@code spiegel.data-sources}, ADR 0028), read with the
 * existing Spring binding of spiegel-bootstrap so the tool resolves the source's <b>public</b>
 * credential exactly as the runtime does, instead of trusting an arbitrary raw key name (product
 * owner follow-up choice "Koppel aan bronconfiguratie", spec 094, AC-2.1; ADR 0026, decision 2,
 * amended 2026-11-01: spiegel-tools reuses the binding and checks of spiegel-bootstrap).
 *
 * <p>Review turn 2, finding 3: binding success alone is insufficient — the bound source is checked
 * with the runtime's own validation through the existing public entry {@link
 * ConfigurationValidator#validate(SpiegelProperties)}, scoped to the target source, and must be a
 * SPARQL source with a URL before any key resolution or HTTP request. The public-only lookup
 * (PUBLIC first, then the credential-key fallback) runs only after that validation.
 *
 * <p>Failures are configuration errors reported before any HTTP request, with a generic message:
 * raw parser/binder/validation detail is never attached, because it can echo file content (review
 * turn 1, finding 1, sanitization preserved).
 */
final class SourceConfiguration {

  private final Map<String, DataSourceProperties> dataSources;

  private SourceConfiguration(Map<String, DataSourceProperties> dataSources) {
    this.dataSources = dataSources;
  }

  /**
   * Reads the reviewed configuration file and binds {@code spiegel.data-sources} with the same
   * Spring binding the runtime uses.
   *
   * @throws IllegalArgumentException when the file cannot be read or bound (malformed
   *     configuration)
   */
  static SourceConfiguration load(Path file) {
    try {
      List<PropertySource<?>> sources =
          new YamlPropertySourceLoader().load("reviewed", new FileSystemResource(file));
      StandardEnvironment environment = new StandardEnvironment();
      sources.forEach(source -> environment.getPropertySources().addLast(source));
      Map<String, DataSourceProperties> bound =
          Binder.get(environment)
              .bind(
                  "spiegel.data-sources", Bindable.mapOf(String.class, DataSourceProperties.class))
              .orElse(Map.of());
      return new SourceConfiguration(bound);
    } catch (IOException | RuntimeException e) {
      // Generic message only: no parser/binder message or cause, which could echo file content.
      throw new IllegalArgumentException(
          "the reviewed configuration " + file + " could not be read");
    }
  }

  /**
   * The bound data source, after the runtime's own validation (review turn 2, finding 3). The
   * source must exist, be a SPARQL source (this tool runs SPARQL) and carry a URL, and the runtime
   * validator must report no violation for it (unsupported kind, missing URL, unknown level name,
   * graph-permissions rules). Violations about other concerns (e.g. tenants, which this tool does
   * not read) are out of scope.
   *
   * @throws IllegalArgumentException when the source is unknown, not SPARQL, has no URL, or fails
   *     runtime validation — rejected before any HTTP request
   */
  DataSourceProperties requireValidSparqlSource(String source) {
    DataSourceProperties dataSource = dataSources.get(source);
    if (dataSource == null) {
      throw new IllegalArgumentException(
          "the reviewed configuration names no data source '" + source + "'");
    }
    if (!"sparql".equals(dataSource.kind())) {
      throw new IllegalArgumentException(
          "the data source '"
              + source
              + "' is not a SPARQL source; the label query runs on SPARQL only (spec 094, AC-2.1)");
    }
    // The runtime's own validation, through its existing public entry, scoped to this source.
    SpiegelProperties properties =
        new SpiegelProperties(dataSources, Map.of(), List.of(), null, null);
    boolean sourceViolation =
        ConfigurationValidator.validate(properties).stream()
            .anyMatch(violation -> violation.contains("data source '" + source + "'"));
    if (sourceViolation || dataSource.url() == null) {
      throw new IllegalArgumentException(
          "the data source '" + source + "' failed runtime validation (kind, url or level names)");
    }
    return dataSource;
  }

  /**
   * The source's <b>public</b> credential key, with the runtime's exact semantics (FR-AC-03; {@code
   * SparqlQueryPort.authorizationFor} at the public level): {@code level-credential-keys.PUBLIC}
   * when present, otherwise the source {@code credential-key} fallback. Level names are uppercase
   * in the reviewed configuration, as the runtime uppercases the caller's level for the lookup.
   * Call only after {@link #requireValidSparqlSource(String)}.
   *
   * @throws IllegalArgumentException when the source is unknown or configures no public credential
   *     key — rejected before any HTTP request, so an internal or level key is never used
   */
  String publicCredentialKey(String source) {
    DataSourceProperties dataSource = dataSources.get(source);
    if (dataSource == null) {
      throw new IllegalArgumentException(
          "the reviewed configuration names no data source '" + source + "'");
    }
    String key =
        dataSource.levelCredentialKeys().getOrDefault("PUBLIC", dataSource.credentialKey());
    if (key == null || key.isBlank()) {
      throw new IllegalArgumentException(
          "the data source '"
              + source
              + "' configures no public credential key (level-credential-keys.PUBLIC or"
              + " credential-key); an internal or level key is never used (spec 094, AC-2.1)");
    }
    return key;
  }
}
