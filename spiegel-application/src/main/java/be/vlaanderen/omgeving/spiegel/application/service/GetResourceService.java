package be.vlaanderen.omgeving.spiegel.application.service;

import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.EventPublisher;
import be.vlaanderen.omgeving.spiegel.application.port.out.EventPublisher.Event;
import be.vlaanderen.omgeving.spiegel.application.port.out.NoOpEventPublisher;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.MovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.RemovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.util.Objects;
import java.util.Set;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.Triple;
import org.apache.commons.rdf.simple.SimpleRDF;

/**
 * Application service that implements {@link GetResourceUseCase}.
 *
 * <p>Delegates the actual lookup of a resource's RDF description to a {@link ResourceRepository},
 * and throws a {@link ResourceNotFoundException} when the repository does not have a description
 * for the requested resource.
 *
 * <p>Caps every description at the ceiling of its tenant (NFR-OPS-09, ADR 0032 decision 2): a
 * description larger than the ceiling is not a failure, it is cut off at the ceiling and marked as
 * incomplete with one extra triple, {@code <resource> <https://w3id.org/spiegel/ns/incomplete>
 * "true"}, so that it is never cut off silently. A description within the ceiling is returned
 * untouched.
 *
 * <p>When the description records a move or a removal of the resource (FR-URI-08/10), the service
 * publishes the detected event through its {@link EventPublisher} (FR-ES-01, feature 044, phase 1
 * write side) before it answers the move or removal; the default publisher is the no-op {@link
 * NoOpEventPublisher}, so a service without one behaves exactly as before.
 *
 * <p>Since feature 060 (FR-URI-09, phase 2, ADR 0088) the lifecycle scan looks for a move or a
 * tombstone only when the description comes back empty apart from the marker, the literal reading
 * of FR-URI-11: a withdrawn or ended resource that keeps its description — a dissolved
 * organisation, a deprecated concept — keeps its {@code 200}, and its {@code dct:isReplacedBy}
 * reads as a successor, not as a move. Any other triple blocks the scan, whatever its subject, so
 * triples whose subject is another resource (referring triples an endpoint's configured queries
 * fetch) block the marker exactly like the resource's own triples do; that also answers open
 * question 49, and no extra query is needed.
 *
 * <p>Todo: Configure this service with the appropriate configuration class(es) during bootstrap.
 * Todo: For a given resource, determine the specific {@link ResourceRepository} adapter instance to
 * use based on that configuration.
 */
public class GetResourceService implements GetResourceUseCase {

  /**
   * The predicate of the triple that marks a description as incomplete when it reached the ceiling
   * (NFR-OPS-09, ADR 0032 decision 2). The triple is {@code <resource IRI>
   * <https://w3id.org/spiegel/ns/incomplete> "true"}: its subject is the described resource, its
   * object the plain literal {@code "true"}.
   */
  public static final String INCOMPLETE_PREDICATE = "https://w3id.org/spiegel/ns/incomplete";

  private final ResourceRepository resourceRepository;
  private final DescriptionCeiling ceiling;
  private final EventPublisher eventPublisher;

  /**
   * Creates the service with the shipped ceiling of {@link DescriptionCeiling#DEFAULT_MAX_TRIPLES}
   * triples per description and a no-op event publisher.
   */
  public GetResourceService(ResourceRepository resourceRepository) {
    this(resourceRepository, DescriptionCeiling.defaults());
  }

  /**
   * Creates the service with one ceiling for every tenant and a no-op event publisher.
   *
   * @param maxDescriptionTriples the ceiling of every tenant
   */
  public GetResourceService(ResourceRepository resourceRepository, int maxDescriptionTriples) {
    this(resourceRepository, DescriptionCeiling.of(maxDescriptionTriples));
  }

  /** Creates the service with the given ceiling per tenant and a no-op event publisher. */
  public GetResourceService(ResourceRepository resourceRepository, DescriptionCeiling ceiling) {
    this(resourceRepository, ceiling, new NoOpEventPublisher());
  }

  /** Creates the service with the given ceiling per tenant and the given event publisher. */
  public GetResourceService(
      ResourceRepository resourceRepository,
      DescriptionCeiling ceiling,
      EventPublisher eventPublisher) {
    this.resourceRepository = Objects.requireNonNull(resourceRepository, "resourceRepository");
    this.ceiling = Objects.requireNonNull(ceiling, "ceiling");
    this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher");
  }

  /** The predicates that record a move of the resource (FR-URI-08/11): {@code dct:isReplacedBy}. */
  private static final String DCT_IS_REPLACED_BY = "http://purl.org/dc/terms/isReplacedBy";

  /** {@code owl:sameAs} also records a move, where both URIs denote exactly the same thing. */
  private static final String OWL_SAME_AS = "http://www.w3.org/2002/07/owl#sameAs";

  /**
   * The predicates that record a move or a removal of the resource (FR-URI-08/10/11): {@code
   * dct:isReplacedBy}, {@code owl:sameAs} and the {@code spiegel:removed} tombstone. Since feature
   * 060 (FR-URI-09, ADR 0088) they only answer {@code 301}/{@code 410} when they are the only
   * triples the description holds about the resource itself.
   */
  private static final Set<String> LIFECYCLE_PREDICATES =
      Set.of(DCT_IS_REPLACED_BY, OWL_SAME_AS, RemovedException.REMOVED_PREDICATE);

  @Override
  public Graph getResourceDescription(
      UserContext userContext, SpResource resource, Profile profile) {
    Graph description =
        resourceRepository
            .findByResource(userContext, resource, profile)
            .orElseThrow(() -> new ResourceNotFoundException(resource));
    // FR-URI-08/10/11: a move or removal is data on the resource itself; since feature 060
    // (FR-URI-09, ADR 0088) it answers 301/410 only when the description comes back empty apart
    // from the marker, as FR-URI-11 prescribes, and an empty description without one is not found.
    checkLifecycle(description, resource);
    return capAtCeiling(description, resource);
  }

  /**
   * Throws {@link MovedException} when the description records a move of the resource, {@link
   * RemovedException} when it records a removal (FR-URI-10). Before throwing, publishes the
   * detected event through the {@link EventPublisher} (FR-ES-01, feature 044): the event carries
   * the resource's URI, its tenant and the event type, so the domain's event stream can announce
   * what the data already records. Publishing is best-effort and never breaks the answer.
   *
   * <p>Since feature 060 (FR-URI-09, phase 2, ADR 0088, amending ADR 0038) the scan fires only when
   * the description comes back empty apart from the lifecycle markers, the literal reading of
   * FR-URI-11: any other triple means the description is not empty and no marker is read. That
   * holds for the resource's own triples and for referring triples alike — triples whose subject is
   * another resource, fetched by an endpoint's configured queries (ADR 0032). A withdrawn or ended
   * resource that keeps its triples keeps its {@code 200} description, and a {@code
   * dct:isReplacedBy} on it names its successor rather than a move. Open question 49 is answered by
   * the same rule: a removed resource to which others still refer answers {@code 200} on an
   * endpoint whose queries fetch those referring triples, and the scan still needs no extra query.
   */
  private void checkLifecycle(Graph description, SpResource resource) {
    String resourceUri = resourceUriOf(resource);
    IRI subject = new SimpleRDF().createIRI(resourceUri);
    for (Triple triple : description.iterate()) {
      if (!LIFECYCLE_PREDICATES.contains(triple.getPredicate().getIRIString())) {
        // The description did not come back empty: FR-URI-11 looks for a move or a tombstone only
        // when it does, so no marker is read, whatever the triple's subject. A withdrawn resource
        // that keeps its description keeps its 200 (FR-URI-09), and referring triples of other
        // resources block the marker just like the resource's own triples do (open question 49).
        // Marker triples stay in the description as data.
        return;
      }
    }
    for (Triple triple : description.iterate()) {
      if (!triple.getSubject().equals(subject)) {
        continue;
      }
      String predicate = triple.getPredicate().getIRIString();
      if ((DCT_IS_REPLACED_BY.equals(predicate) || OWL_SAME_AS.equals(predicate))
          && triple.getObject() instanceof IRI target) {
        eventPublisher.publish(
            Event.moved(tenantIdOf(resource), resourceUri, target.getIRIString()));
        throw new MovedException(target.getIRIString());
      }
      if (RemovedException.REMOVED_PREDICATE.equals(predicate)) {
        String removedAt =
            triple.getObject() instanceof org.apache.commons.rdf.api.Literal literal
                ? literal.getLexicalForm()
                : null;
        eventPublisher.publish(Event.removed(tenantIdOf(resource), resourceUri, removedAt));
        throw new RemovedException(removedAt);
      }
    }
  }

  /**
   * Caps the description at the ceiling of the resource's tenant: keeps its first {@code max}
   * triples in the graph's iteration order and adds the incomplete mark, or returns it untouched
   * when it is within the ceiling. The description of the repository is never modified.
   */
  private Graph capAtCeiling(Graph description, SpResource resource) {
    int max = ceiling.maxFor(tenantIdOf(resource));
    if (description.size() <= max) {
      return description;
    }
    SimpleRDF rdf = new SimpleRDF();
    Graph capped = rdf.createGraph();
    int kept = 0;
    for (Triple triple : description.iterate()) {
      if (kept >= max) {
        break;
      }
      capped.add(triple);
      kept++;
    }
    capped.add(
        rdf.createIRI(resourceUriOf(resource)),
        rdf.createIRI(INCOMPLETE_PREDICATE),
        rdf.createLiteral("true"));
    return capped;
  }

  /**
   * The tenant of the resource: the part before the {@code :} of its config id, which the inbound
   * adapter sets to {@code tenantId:endpointPath}.
   */
  private static String tenantIdOf(SpResource resource) {
    String configId = resource.configid();
    if (configId == null) {
      return null;
    }
    int colon = configId.indexOf(':');
    return colon > 0 ? configId.substring(0, colon) : null;
  }

  /** The resource's URI, rebuilt from its namespace, pad and local id. */
  private static String resourceUriOf(SpResource resource) {
    return resource.namespace() + resource.pad() + "/" + resource.localid();
  }
}
