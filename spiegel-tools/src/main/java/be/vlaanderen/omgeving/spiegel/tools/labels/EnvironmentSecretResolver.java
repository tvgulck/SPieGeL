package be.vlaanderen.omgeving.spiegel.tools.labels;

import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;

/**
 * The platform's secret-store convention for a command-line run (ADR 0028, decision 6): a
 * credential key resolves to the {@code username:password} secret of the environment variable
 * {@code SPIEGEL_SECRET_<KEY>}, where {@code <KEY>} is the key trimmed, uppercased and with every
 * non-alphanumeric character replaced by an underscore — exactly the environment lookup of the
 * runtime's {@code ApplicationConfig.secretStore()} bean, so the refresh CI job supplies the
 * source's public credentials through the same mechanism as the platform.
 *
 * <p>Intentional difference, pinned by {@code LabelExtractorCredentialsTest} (review turn 1,
 * finding 4e): the runtime bean applies no blank filter and would treat a blank environment value
 * as present; this resolver fails closed on a blank value rather than sending an empty credential.
 * The secret value itself is never logged or reported.
 */
final class EnvironmentSecretResolver implements SecretResolver {

  private final Function<String, String> environment;

  /** The production resolver: reads the real process environment. */
  EnvironmentSecretResolver() {
    this(System::getenv);
  }

  /**
   * A resolver over a given environment lookup, for tests — an in-JVM test cannot set real
   * environment variables. The production entry points use the no-arg constructor.
   */
  EnvironmentSecretResolver(Function<String, String> environment) {
    this.environment = environment;
  }

  /** The name of the environment variable that holds the secret of a credential key. */
  static String environmentVariableFor(String key) {
    return "SPIEGEL_SECRET_" + key.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "_");
  }

  @Override
  public Optional<String> secret(String key) {
    if (key == null || key.isBlank()) {
      return Optional.empty();
    }
    return Optional.ofNullable(environment.apply(environmentVariableFor(key)))
        .filter(secret -> !secret.isBlank());
  }
}
