package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.util.ArrayList;
import java.util.List;

/**
 * The cross-endpoint successor document-URL mapping (FR-URI-09, feature 085, ADR 0113): the
 * successor link of a withdrawn resource's status banner points at the successor's document URL
 * when <em>any</em> configured endpoint of the tenant can map it — not only the serving endpoint,
 * as feature 068 (ADR 0096) mapped it. ADR 0096 named this refinement explicitly and left it out of
 * phase 3; this class is that refinement, and nothing else changes: the mapping arithmetic is still
 * {@link ResourceUriTemplates}' — the same mapping a move's {@code Location} uses (FR-URI-08, ADR
 * 0038) — and a successor that no endpoint matches keeps its raw URI.
 *
 * <p>The candidate order is fixed and deterministic: the <strong>serving endpoint first</strong>,
 * then every other <strong>document</strong> endpoint of the tenant that carries a resource URI
 * template and a path, <strong>in configuration order</strong>. Collection endpoints are
 * deliberately excluded: ADR 0096 named document endpoints, and a collection page is not a
 * resource's document page. The first candidate whose resource template matches the successor URI
 * wins, so a successor that matches several endpoints maps through the serving endpoint when it is
 * one of them, and otherwise through the first matching endpoint in configuration order. When the
 * resource template and the path template have the same shape (an {@code ns} endpoint whose
 * template is its own URL), the mapping is the identity for matching URIs, so a term's successor
 * that is another term of the same document keeps working as the anchor in the same document.
 */
final class SuccessorDocumentUrlMapper {

  private final TenantConfiguration tenant;
  private final List<EndpointConfiguration> candidates;

  private SuccessorDocumentUrlMapper(
      TenantConfiguration tenant, List<EndpointConfiguration> candidates) {
    this.tenant = tenant;
    this.candidates = candidates;
  }

  /**
   * Builds the mapper of a serving document endpoint: the serving endpoint first, then every other
   * document endpoint of the tenant with a resource URI template and a path, in configuration
   * order. Endpoints without a resource template (the {@code sparql}, {@code page}, {@code
   * redirect}, … kinds) and collection endpoints are left out; the serving endpoint is tried first
   * even when it is also in the tenant's list, and is not tried twice.
   */
  static SuccessorDocumentUrlMapper of(
      TenantConfiguration tenant, EndpointConfiguration servingEndpoint) {
    List<EndpointConfiguration> candidates = new ArrayList<>();
    candidates.add(servingEndpoint);
    for (EndpointConfiguration candidate : tenant.endpoints()) {
      if (!candidate.equals(servingEndpoint)
          && candidate.kind() == EndpointConfiguration.Kind.DOCUMENT
          && candidate.resource() != null
          && candidate.path() != null) {
        candidates.add(candidate);
      }
    }
    return new SuccessorDocumentUrlMapper(tenant, List.copyOf(candidates));
  }

  /**
   * The document URL of a successor URI: the first candidate endpoint whose resource template
   * matches the URI maps it into its own path template — the serving endpoint first, then the other
   * endpoints of the tenant in configuration order; the URI itself when no endpoint matches (the
   * raw-URI fallback of ADR 0096, identical to ADR 0038's for a move's {@code Location}).
   */
  String documentUrlOf(String successorUri) {
    for (EndpointConfiguration candidate : candidates) {
      String documentUrl =
          ResourceUriTemplates.documentUrlIfMatches(tenant, candidate, successorUri);
      if (documentUrl != null) {
        return documentUrl;
      }
    }
    return successorUri;
  }
}
