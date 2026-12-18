package be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration;

import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import java.time.Duration;

/**
 * The binding of one configured data source for the web adapter (feature 008): the port that runs
 * caller's queries on it (FR-SPARQL-01), its time-out, and the maximum number of results per query
 * (ADR 0011, decision 9; NFR-OPS-02).
 */
public record DataSourceBinding(QueryPort queryPort, Duration timeout, int maxResults) {}
