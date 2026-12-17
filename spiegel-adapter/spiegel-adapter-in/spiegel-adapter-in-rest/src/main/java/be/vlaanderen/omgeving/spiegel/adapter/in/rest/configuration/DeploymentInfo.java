package be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration;

/**
 * Identifies this deployment of SPieGeL: one boot of the application (ADR 0020, decision 3). The
 * boot id bounds the description cache to this deployment and is the per-boot data version of every
 * entity tag, so that a restart — and later a cache shared between nodes — never serves
 * descriptions of another version.
 *
 * <p>The bootstrap generates the id once per boot and wires it into both the cache and the web
 * adapter.
 *
 * @param bootId a random id generated once per boot, e.g. a UUID
 */
public record DeploymentInfo(String bootId) {}
