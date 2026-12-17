package be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.servlet.mvc.condition.RequestCondition;

/**
 * Keeps the endpoints of different tenants apart: an endpoint mapping only matches when {@link
 * TenantFilter} resolved the request to the same tenant. When several tenants match, a tenant
 * matched by path prefix wins from one matched by host name alone (ADR 0031, decisions 6 and 8).
 */
public class TenantRequestCondition implements RequestCondition<TenantRequestCondition> {

  private final TenantConfiguration tenant;

  public TenantRequestCondition(TenantConfiguration tenant) {
    this.tenant = tenant;
  }

  public TenantConfiguration getTenant() {
    return tenant;
  }

  @Override
  public TenantRequestCondition combine(TenantRequestCondition other) {
    return this;
  }

  @Override
  public TenantRequestCondition getMatchingCondition(HttpServletRequest request) {
    Object resolved = request.getAttribute(TenantResolver.TENANT_ATTRIBUTE);
    return tenant.equals(resolved) ? this : null;
  }

  @Override
  public int compareTo(TenantRequestCondition other, HttpServletRequest request) {
    boolean thisPrefix = tenant.matchPathPrefix() != null;
    boolean otherPrefix = other.tenant.matchPathPrefix() != null;
    return Boolean.compare(otherPrefix, thisPrefix);
  }
}
