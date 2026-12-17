package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Gives every request a UUID request identifier (FR-4, NFR-OPS-05): it is stored as a request
 * attribute and in the MDC under {@value #MDC_KEY}, so that the error advices can put it in the
 * problem's {@code instance} as a {@code urn:uuid:} URI and the logs can be traced by it. After the
 * rest of the chain has run, exactly one structured log entry is written with the request
 * identifier, the response status and the duration (AC-4.7). Runs before {@code TenantFilter}.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

  /** Request attribute holding the request identifier. */
  public static final String REQUEST_ID_ATTRIBUTE = RequestIdFilter.class.getName() + ".requestId";

  /** The MDC key the request identifier is logged under. */
  public static final String MDC_KEY = "requestId";

  private static final Logger log = LoggerFactory.getLogger(RequestIdFilter.class);

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String requestId = UUID.randomUUID().toString();
    request.setAttribute(REQUEST_ID_ATTRIBUTE, requestId);
    MDC.put(MDC_KEY, requestId);
    long start = System.nanoTime();
    try {
      chain.doFilter(request, response);
    } finally {
      long durationMs = (System.nanoTime() - start) / 1_000_000;
      log.info(
          "request requestId={} method={} path={} status={} durationMs={}",
          requestId,
          request.getMethod(),
          request.getRequestURI(),
          response.getStatus(),
          durationMs);
      MDC.remove(MDC_KEY);
    }
  }

  /**
   * The request identifier of the request: the attribute set by this filter, the MDC value, or a
   * fresh UUID when the filter did not run (for example in a unit test without the filter).
   *
   * @param request the incoming request
   * @return the request identifier
   */
  public static String requestIdOf(HttpServletRequest request) {
    Object attribute = request.getAttribute(REQUEST_ID_ATTRIBUTE);
    if (attribute != null) {
      return attribute.toString();
    }
    String mdc = MDC.get(MDC_KEY);
    if (mdc != null) {
      return mdc;
    }
    return UUID.randomUUID().toString();
  }

  /**
   * The {@code instance} URI of a problem response for the request: {@code urn:uuid:} followed by
   * the request identifier (AC-4.1, ADR 0016 decision 4).
   *
   * @param request the incoming request
   * @return the {@code instance} URI
   */
  public static URI instanceOf(HttpServletRequest request) {
    return URI.create("urn:uuid:" + requestIdOf(request));
  }
}
