package be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration;

import java.util.List;

/**
 * The configuration of the web adapter: the tenants it serves and the addresses of the reverse
 * proxies whose {@code X-Forwarded-*} headers it trusts (ADR 0022, FR-1).
 *
 * @param tenants the tenants, matched per request by host name or path prefix
 * @param trustedProxies remote addresses (IPs) allowed to set {@code X-Forwarded-Host}; loopback is
 *     always trusted
 */
public record WebAdapterConfiguration(
    List<TenantConfiguration> tenants, List<String> trustedProxies) {}
