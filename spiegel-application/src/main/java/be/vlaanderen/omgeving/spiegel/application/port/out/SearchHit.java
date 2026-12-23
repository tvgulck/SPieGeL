package be.vlaanderen.omgeving.spiegel.application.port.out;

/**
 * One keyword-search hit (FR-SRCH-01, feature 035): a resource of the data source whose label
 * matches the caller's keyword, with the resource's URI and its label.
 *
 * @param uri the URI of the matching resource
 * @param label the label of the matching resource; {@code null} when the resource has no label, in
 *     which case the caller shows the URI itself
 */
public record SearchHit(String uri, String label) {}
