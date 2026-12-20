package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Feature 020 (FR-AC-03): a data source can map each access level to its own read-only credentials.
 * The port picks the level's credential key, falling back to the data source's default key, and
 * resolves it through the secret store into a Basic {@code Authorization} header.
 */
class SparqlQueryPortCredentialsTest {

  private static final URI ENDPOINT = URI.create("https://store.example.org/sparql");

  private static SparqlQueryPort port(Map<String, String> keys, Map<String, String> secrets) {
    return new SparqlQueryPort(
        ENDPOINT, null, keys, "default-key", key -> Optional.ofNullable(secrets.get(key)));
  }

  @Test
  void aLevelUsesItsOwnCredentialKey() {
    SparqlQueryPort port =
        port(
            Map.of("INTERNAL", "internal-key"),
            Map.of("internal-key", "internal-user:internal-pass"));
    assertThat(port.authorizationFor("internal"))
        .isEqualTo(
            "Basic "
                + java.util.Base64.getEncoder()
                    .encodeToString(
                        "internal-user:internal-pass"
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
  }

  @Test
  void aLevelWithoutItsOwnKeyFallsBackToTheDefaultKey() {
    SparqlQueryPort port =
        port(Map.of("INTERNAL", "internal-key"), Map.of("default-key", "public-user:public-pass"));
    assertThat(port.authorizationFor("confidential"))
        .isEqualTo(
            "Basic "
                + java.util.Base64.getEncoder()
                    .encodeToString(
                        "public-user:public-pass"
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
  }

  @Test
  void noKeyOrNoSecretMeansNoAuthorizationHeader() {
    assertThat(port(Map.of(), Map.of()).authorizationFor("public")).isNull();
    assertThat(port(Map.of("INTERNAL", "missing"), Map.of()).authorizationFor("internal")).isNull();
    assertThat(port(null, Map.of()).authorizationFor(null)).isNull();
  }
}
