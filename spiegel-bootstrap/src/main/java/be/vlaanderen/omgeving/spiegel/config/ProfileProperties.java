package be.vlaanderen.omgeving.spiegel.config;

import java.util.List;

/**
 * One profile of a document endpoint: the queries that define the description (ADR 0032). The
 * queries are trusted configuration and are not checked when the configuration is loaded (ADR 0011,
 * amended 2026-12-17).
 *
 * @param queries the SPARQL query templates of this profile, as multi-line strings
 */
public record ProfileProperties(List<String> queries) {}
