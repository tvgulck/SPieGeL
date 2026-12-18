package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.out.RateLimitPort;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * Checks the rate limit of every request (ADR 0022, decision 5; request flow, step 4): the client
 * by its address as passed on by the proxy, the tenant resolved by {@code TenantFilter}, and the
 * kind of the endpoint the request is for, counted through the {@link RateLimitPort}. A client over
 * its limit is answered with {@code 429}, problem type {@code
 * https://w3id.org/spiegel/problem/rate-limited} (ADR 0016), {@code Retry-After} with the window of
 * the limiter and {@code Cache-Control: no-store}, before any query runs. The client's address is
 * only used as a counter key, never logged (ADR 0018).
 *
 * <p>Runs after {@link RequestIdFilter} and {@code TenantFilter}, so the request identifier and the
 * tenant are already known, and before any endpoint handler.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class RateLimitFilter extends OncePerRequestFilter {

  /** The problem type of a {@code 429} (ADR 0016, request flow step E7). */
  public static final URI RATE_LIMITED_TYPE =
      URI.create("https://w3id.org/spiegel/problem/rate-limited");

  /** The tenant id counted when no tenant matched the request. */
  public static final String NO_TENANT = "none";

  /** The kind counted when no endpoint of the tenant matches the request's first path segment. */
  public static final String OTHER_KIND = "other";

  private static final String X_FORWARDED_FOR = "X-Forwarded-For";

  private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

  private final RateLimitPort rateLimitPort;
  private final WebAdapterConfiguration configuration;
  private final RateLimitProperties properties;
  private final ObjectMapper objectMapper;
  private final MetricsRecorder metrics;

  public RateLimitFilter(
      RateLimitPort rateLimitPort,
      WebAdapterConfiguration configuration,
      RateLimitProperties properties,
      ObjectMapper objectMapper,
      MetricsRecorder metrics) {
    this.rateLimitPort = rateLimitPort;
    this.configuration = configuration;
    this.properties = properties;
    this.objectMapper = objectMapper;
    this.metrics = metrics;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    TenantConfiguration tenant = tenantOf(request);
    String tenantId = tenant != null ? tenant.id() : NO_TENANT;
    String kind = kindOf(request, tenant);
    String clientId = clientIdOf(request);
    if (!rateLimitPort.tryAcquire(clientId, tenantId, kind)) {
      // The client's address stays out of the log: only the request id is logged (ADR 0018).
      log.warn(
          "Request {} is over its rate limit for tenant '{}' and kind '{}'",
          RequestIdFilter.requestIdOf(request),
          tenantId,
          kind);
      // NFR-OPS-05: every rate-limited request is counted per tenant and kind.
      metrics.recordRateLimited(tenantId, kind);
      writeRateLimited(request, response);
      return;
    }
    chain.doFilter(request, response);
  }

  /**
   * The client's address: the first address of {@code X-Forwarded-For} when the request comes from
   * a trusted proxy, the remote address otherwise. The header is trusted only from the configured
   * proxy addresses and from loopback, the same rule as {@link TenantResolver} applies to {@code
   * X-Forwarded-Host} (ADR 0022, decision 3).
   */
  private String clientIdOf(HttpServletRequest request) {
    String forwarded = request.getHeader(X_FORWARDED_FOR);
    if (forwarded != null && !forwarded.isBlank() && isTrustedProxy(request.getRemoteAddr())) {
      return forwarded.split(",")[0].trim();
    }
    return request.getRemoteAddr();
  }

  private boolean isTrustedProxy(String remoteAddr) {
    return configuration.trustedProxies().contains(remoteAddr)
        || "127.0.0.1".equals(remoteAddr)
        || "0:0:0:0:0:0:0:1".equals(remoteAddr);
  }

  private static TenantConfiguration tenantOf(HttpServletRequest request) {
    Object attribute = request.getAttribute(TenantResolver.TENANT_ATTRIBUTE);
    return attribute instanceof TenantConfiguration tenant ? tenant : null;
  }

  /**
   * The kind of the endpoint the request is for: the kind of the tenant's endpoint whose path
   * starts with the same segment, {@code sparql} for a {@code /sparql} path, or {@code other}.
   */
  private static String kindOf(HttpServletRequest request, TenantConfiguration tenant) {
    String first = firstSegment(request.getRequestURI());
    if (tenant != null) {
      for (EndpointConfiguration endpoint : tenant.endpoints()) {
        if (firstSegment(endpoint.path()).equals(first)) {
          return endpoint.kind().name().toLowerCase(Locale.ROOT);
        }
      }
    }
    return RateLimitProperties.SPARQL_KIND.equals(first)
        ? RateLimitProperties.SPARQL_KIND
        : OTHER_KIND;
  }

  private static String firstSegment(String path) {
    String trimmed = path.startsWith("/") ? path.substring(1) : path;
    int slash = trimmed.indexOf('/');
    return slash < 0 ? trimmed : trimmed.substring(0, slash);
  }

  /** Writes the {@code 429} problem: problem+json with {@code Retry-After} and no-store. */
  private void writeRateLimited(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(properties.windowSeconds()));
    response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    Map<String, Object> problem = new LinkedHashMap<>();
    problem.put("type", RATE_LIMITED_TYPE.toString());
    problem.put("title", "Too Many Requests");
    problem.put("status", HttpStatus.TOO_MANY_REQUESTS.value());
    problem.put("detail", "The client is over its rate limit for this tenant and kind of request");
    problem.put("instance", RequestIdFilter.instanceOf(request).toString());
    response.getWriter().write(objectMapper.writeValueAsString(problem));
  }
}
