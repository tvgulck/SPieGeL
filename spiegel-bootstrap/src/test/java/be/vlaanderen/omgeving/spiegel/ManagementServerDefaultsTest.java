package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * NFR-SEC-08 (feature 090, ADR 0118): the shipped default keeps the diagnostic and administration
 * endpoints off the public port. The management server gets its own port and binds to loopback, so
 * {@code /admin} is unreachable from the network by construction, while health, the probes
 * (NFR-OPS-04) and metrics (NFR-OPS-05) stay exposed on the management server. This test pins those
 * defaults in {@code application.yml}, so a change that exposes {@code /admin} publicly again fails
 * the build.
 */
class ManagementServerDefaultsTest {

  private static PropertySource<?> applicationYml() throws IOException {
    return new YamlPropertySourceLoader()
        .load("application.yml", new ClassPathResource("application.yml"))
        .get(0);
  }

  private static String property(PropertySource<?> source, String key) {
    return String.valueOf(source.getProperty(key));
  }

  @Test
  void theManagementServerBindsToLoopbackOnItsOwnPort() throws IOException {
    PropertySource<?> yml = applicationYml();
    assertThat(property(yml, "management.server.address")).isEqualTo("127.0.0.1");
    assertThat(property(yml, "management.server.port")).isEqualTo("8081");
    // The main server port is not set and defaults to 8080; the management port must differ,
    // because only a separate management port takes the endpoints off the public port and makes
    // the bind address take effect.
    assertThat(yml.getProperty("server.port")).isNull();
    assertThat(property(yml, "management.server.port")).isNotEqualTo("8080");
  }

  @Test
  void healthProbesAndMetricsStayExposedOnTheManagementServer() throws IOException {
    PropertySource<?> yml = applicationYml();
    assertThat(property(yml, "management.endpoints.web.base-path")).isEqualTo("/admin");
    assertThat(property(yml, "management.endpoints.web.exposure.include"))
        .contains("health", "info", "metrics");
    assertThat(property(yml, "management.endpoint.health.probes.enabled")).isEqualTo("true");
  }
}
