package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * NFR-SEC-08 (feature 090, ADR 0118), verified against the running application: the public port no
 * longer serves the diagnostic and administration endpoints, and the separate management server
 * answers them on loopback only — health, the liveness and readiness probes (NFR-OPS-04) and
 * metrics (NFR-OPS-05) included. The store URL points at a closed port, so the health check of
 * NFR-OPS-04 fails fast and deterministically, without network access.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "management.server.port=0",
      "spiegel.data-sources.store.url=http://127.0.0.1:1/sparql"
    })
class ManagementServerExposureTest {

  @LocalServerPort int mainPort;

  @LocalManagementPort int managementPort;

  private final HttpClient client =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

  private HttpResponse<String> get(int port, String path) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .timeout(Duration.ofSeconds(10))
            .GET()
            .build();
    return client.send(request, HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void thePublicPortDoesNotServeTheAdminEndpoints() throws Exception {
    assertThat(get(mainPort, "/admin/health").statusCode()).isEqualTo(404);
    assertThat(get(mainPort, "/admin/metrics").statusCode()).isEqualTo(404);
    assertThat(get(mainPort, "/admin/info").statusCode()).isEqualTo(404);
  }

  @Test
  void theManagementPortServesTheProbesAndMetricsOnLoopback() throws Exception {
    HttpResponse<String> liveness = get(managementPort, "/admin/health/liveness");
    assertThat(liveness.statusCode()).isEqualTo(200);
    assertThat(liveness.body()).contains("\"status\":\"UP\"");

    assertThat(get(managementPort, "/admin/health/readiness").statusCode()).isEqualTo(200);
    assertThat(get(managementPort, "/admin/metrics").statusCode()).isEqualTo(200);
    assertThat(get(managementPort, "/admin/info").statusCode()).isEqualTo(200);
  }

  @Test
  void theManagementPortHealthReallyChecksTheConfiguredDataSource() throws Exception {
    // The store URL of this test points at a closed port, so the indicator of NFR-OPS-04 reports
    // DOWN and the endpoint answers 503: health on the management port is the real check of the
    // configured data sources, not a placeholder.
    HttpResponse<String> health = get(managementPort, "/admin/health");
    assertThat(health.statusCode()).isEqualTo(503);
    assertThat(health.body()).contains("\"status\":\"DOWN\"");
  }

  @Test
  void theManagementServerIsNotReachableFromTheNetwork() throws Exception {
    InetAddress nonLoopback = nonLoopbackAddress();
    assumeTrue(nonLoopback != null, "no non-loopback interface in this environment");
    HttpRequest request =
        HttpRequest.newBuilder(
                URI.create(
                    "http://"
                        + nonLoopback.getHostAddress()
                        + ":"
                        + managementPort
                        + "/admin/health/liveness"))
            .timeout(Duration.ofSeconds(5))
            .GET()
            .build();
    try {
      HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
      fail(
          "the management port answers on the non-loopback address "
              + nonLoopback.getHostAddress()
              + " (HTTP "
              + response.statusCode()
              + "), but it must bind to loopback only");
    } catch (java.net.ConnectException | HttpTimeoutException expected) {
      // Nothing listens on the non-loopback address: the management server binds to loopback
      // only, so the network cannot reach the diagnostic and administration endpoints.
    }
  }

  /** The first up, non-loopback IPv4 address of this host, or {@code null} when there is none. */
  private static InetAddress nonLoopbackAddress() throws IOException {
    for (NetworkInterface interface_ : Collections.list(NetworkInterface.getNetworkInterfaces())) {
      if (!interface_.isUp() || interface_.isLoopback()) {
        continue;
      }
      for (InetAddress address : Collections.list(interface_.getInetAddresses())) {
        if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
          return address;
        }
      }
    }
    return null;
  }
}
