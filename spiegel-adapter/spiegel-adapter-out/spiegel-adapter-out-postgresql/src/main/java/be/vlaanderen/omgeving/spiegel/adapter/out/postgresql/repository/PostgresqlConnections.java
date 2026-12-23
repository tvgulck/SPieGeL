package be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository;

import be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Optional;
import java.util.Properties;

/**
 * Opens plain JDBC connections to a PostgreSQL data source (feature 046, FR-DS-02, phase 1): no
 * ORM, no connection pooling beyond what {@link DriverManager} gives by default. The read-only
 * credentials come from the platform's secret store (ADR 0028, decision 6): the data source's
 * {@code credential-key} resolves to a {@code username:password} secret, supplied to the driver as
 * the {@code user} and {@code password} properties. Without a key, or when the key resolves to
 * nothing, the connection is opened with no credentials (e.g. a local trust connection).
 */
public final class PostgresqlConnections {

  private PostgresqlConnections() {}

  /**
   * Opens a connection to the given JDBC URL, with the credentials the secret store resolves for
   * the given key.
   *
   * @param jdbcUrl the JDBC URL, e.g. {@code jdbc:postgresql://db.example.org:5432/mydb}
   * @param credentialKey the key of the {@code username:password} secret; may be {@code null}
   * @param secretStore the platform's secret store; may be {@code null}
   * @return a fresh connection; the caller closes it
   * @throws SQLException when the driver refuses the connection
   */
  public static Connection connect(String jdbcUrl, String credentialKey, SecretStore secretStore)
      throws SQLException {
    Properties credentials = new Properties();
    if (credentialKey != null && !credentialKey.isBlank() && secretStore != null) {
      Optional<String> secret = secretStore.secret(credentialKey);
      if (secret.isPresent()) {
        credentials = credentialsOf(secret.get());
      }
    }
    return DriverManager.getConnection(jdbcUrl, credentials);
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
