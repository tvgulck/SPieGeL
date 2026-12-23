package be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository;

import be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Optional;
import java.util.Properties;

/**
 * Opens plain JDBC connections to a Trino data source (feature 049, FR-DS-02, phase 1). The
 * read-only credentials come from the platform's secret store (ADR 0028, decision 6): the data
 * source's {@code credential-key} resolves to a {@code username:password} secret, supplied to the
 * driver as the {@code user} and {@code password} properties. Without a key, or when the key
 * resolves to nothing, the connection is opened with no credentials (e.g. a local Trino with no
 * authentication).
 *
 * <p>Since feature 064 (ADR 0092) the repository borrows its connections from {@link
 * TrinoConnectionPool}; this class keeps the one-shot {@link #connect(String, String, SecretStore)}
 * for single probes — the health indicator's {@code SELECT 1} — where pooling a single connection
 * would add nothing, and shares the credential resolution with the pool.
 */
public final class TrinoConnections {

  private TrinoConnections() {}

  /**
   * Opens a connection to the given JDBC URL, with the credentials the secret store resolves for
   * the given key.
   *
   * @param jdbcUrl the JDBC URL, e.g. {@code jdbc:trino://trino.example.org:8080/mycatalog}
   * @param credentialKey the key of the {@code username:password} secret; may be {@code null}
   * @param secretStore the platform's secret store; may be {@code null}
   * @return a fresh connection; the caller closes it
   * @throws SQLException when the driver refuses the connection
   */
  public static Connection connect(String jdbcUrl, String credentialKey, SecretStore secretStore)
      throws SQLException {
    return DriverManager.getConnection(jdbcUrl, credentials(credentialKey, secretStore));
  }

  /**
   * Resolves the credential key through the secret store into the JDBC {@code user} and {@code
   * password} properties; without a key, or when the key resolves to nothing, an empty properties
   * object (no credentials). Package-private: shared with {@link TrinoConnectionPool}, which
   * resolves the key once at construction.
   */
  static Properties credentials(String credentialKey, SecretStore secretStore) {
    Properties credentials = new Properties();
    if (credentialKey != null && !credentialKey.isBlank() && secretStore != null) {
      Optional<String> secret = secretStore.secret(credentialKey);
      if (secret.isPresent()) {
        credentials = credentialsOf(secret.get());
      }
    }
    return credentials;
  }

  /**
   * Splits a {@code username:password} secret into the JDBC {@code user} and {@code password}
   * properties; the password is everything after the first colon, so it may contain colons itself.
   * A secret without a colon is a user name without a password.
   */
  static Properties credentialsOf(String secret) {
    Properties credentials = new Properties();
    int colon = secret.indexOf(':');
    if (colon < 0) {
      credentials.setProperty("user", secret);
    } else {
      credentials.setProperty("user", secret.substring(0, colon));
      credentials.setProperty("password", secret.substring(colon + 1));
    }
    return credentials;
  }
}
