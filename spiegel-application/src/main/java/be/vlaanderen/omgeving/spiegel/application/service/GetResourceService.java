package be.vlaanderen.omgeving.spiegel.application.service;

import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.MovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.RemovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.util.Objects;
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

  /**
   * Creates the service with the shipped ceiling of {@link DescriptionCeiling#DEFAULT_MAX_TRIPLES}
   * triples per description.
   */
  public GetResourceService(ResourceRepository resourceRepository) {
    this(resourceRepository, DescriptionCeiling.defaults());
  }

  /** Creates the service with one ceiling for every tenant. */
  public GetResourceService(ResourceRepository resourceRepository, int maxDescriptionTriples) {
    this(resourceRepository, DescriptionCeiling.of(maxDescriptionTriples));
  }

  /** Creates the service with the given ceiling per tenant. */
  public GetResourceService(ResourceRepository resourceRepository, DescriptionCeiling ceiling) {
    this.resourceRepository = Objects.requireNonNull(resourceRepository, "resourceRepository");
    this.ceiling = Objects.requireNonNull(ceiling, "ceiling");
  }

  /** The predicates that record a move of the resource (FR-URI-08/11): {@code dct:isReplacedBy}. */
  private static final String DCT_IS_REPLACED_BY = "http://purl.org/dc/terms/isReplacedBy";

  /** {@code owl:sameAs} also records a move, where both URIs denote exactly the same thing. */
  private static final String OWL_SAME_AS = "http://www.w3.org/2002/07/owl#sameAs";

  @Override
  public Graph getResourceDescription(
      UserContext userContext, SpResource resource, Profile profile) {
    Graph description =
        resourceRepository
            .findByResource(userContext, resource, profile)
            .orElseThrow(() -> new ResourceNotFoundException(resource));
    // FR-URI-08/10/11: a move or removal is data on the resource itself; it takes precedence over
    // an ordinary description, and an empty description without one is not found.
    checkLifecycle(description, resource);
    return capAtCeiling(description, resource);
  }

  /**
   * Throws {@link MovedException} when the description records a move of the resource, {@link
   * RemovedException} when it records a removal (FR-URI-10).
   */
  private static void checkLifecycle(Graph description, SpResource resource) {
    IRI subject = new SimpleRDF().createIRI(resourceUriOf(resource));
    for (Triple triple : description.iterate()) {
      if (!triple.getSubject().equals(subject)) {
        continue;
      }
      String predicate = triple.getPredicate().getIRIString();
      if ((DCT_IS_REPLACED_BY.equals(predicate) || OWL_SAME_AS.equals(predicate))
          && triple.getObject() instanceof IRI target) {
        throw new MovedException(target.getIRIString());
      }
      if (RemovedException.REMOVED_PREDICATE.equals(predicate)) {
        String removedAt =
            triple.getObject() instanceof org.apache.commons.rdf.api.Literal literal
                ? literal.getLexicalForm()
                : null;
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
