package be.vlaanderen.omgeving.spiegel.application.port.out;

import java.util.Optional;

/**
 * Outbound port for the platform's secret store (ADR 0028, decision 6): secrets are referenced by
 * key in the configuration and resolved here, never stored in the configuration itself. Used to
 * resolve the per-access-level read-only credentials of a data source (FR-AC-03).
 */
public interface SecretStore {

  /**
   * Resolves a secret by its key.
   *
   * @param key the key from the configuration, e.g. the {@code credential-key} of a data source
   * @return the secret value, for a credential in the form {@code username:password}; empty when
   *     the key is unknown
   */
  Optional<String> secret(String key);
}
