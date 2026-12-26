package be.vlaanderen.omgeving.spiegel.tools.labels;

import java.util.Optional;

/**
 * Resolves a credential key to a {@code username:password} secret — the contract of the platform's
 * {@code SecretStore} port (ADR 0028, decision 6): configuration names a key, never the secret
 * itself. The tool is a plain command line without the Spring runtime, so it mirrors that port here
 * rather than adding a module dependency; {@code EnvironmentSecretResolver} mirrors the platform's
 * environment-based implementation, and tests inject a fake exactly as the outbound adapter tests
 * inject a fake {@code SecretStore}.
 *
 * <p>This interface is public because {@link LabelExtractor}'s config-aware five-argument entry is
 * the intended programmatic API. Callers outside this package can therefore inject the platform's
 * secret lookup without gaining access to the package-private raw execution engine.
 */
@FunctionalInterface
public interface SecretResolver {

  /**
   * Resolves a secret by its key.
   *
   * @param key the credential key resolved from the reviewed data-source configuration
   * @return the secret value, in the form {@code username:password}; empty when the key is unknown
   */
  Optional<String> secret(String key);
}
