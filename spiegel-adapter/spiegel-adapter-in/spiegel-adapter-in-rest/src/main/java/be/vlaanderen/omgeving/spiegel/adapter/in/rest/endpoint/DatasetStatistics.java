package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.commons.rdf.api.Literal;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.VOID;

/**
 * The derived statistics of a tenant's dataset (FR-HTML-15 derived structure, FR-META-01): the
 * number of triples and the VoID class and property partitions, queried from the tenant's data
 * source at the public access level, bounded, and cached for the boot (NFR-OPS-03 — deriving them
 * is costly on a large store, so they are computed once, not per request). When the data source
 * fails, the description is served without the derived statistics.
 */
public class DatasetStatistics {

  /** The maximum number of class or property partitions published (FR-HTML-15: bounded). */
  public static final int MAX_PARTITIONS = 100;

  private static final String TRIPLES_QUERY = "SELECT (COUNT(*) AS ?count) WHERE { ?s ?p ?o }";

  private static final String CLASS_PARTITIONS_QUERY =
      "SELECT ?class (COUNT(DISTINCT ?s) AS ?count) WHERE { ?s a ?class } GROUP BY ?class"
          + " ORDER BY DESC(?count) LIMIT "
          + MAX_PARTITIONS;

  private static final String PROPERTY_PARTITIONS_QUERY =
      "SELECT ?property (COUNT(*) AS ?count) WHERE { ?s ?property ?o } GROUP BY ?property"
          + " ORDER BY DESC(?count) LIMIT "
          + MAX_PARTITIONS;

  private final TenantConfiguration tenant;
  private final DataSourceBinding binding;

  /** The derived statistics of this boot; computed once, then served from memory. */
  private volatile Stats stats;

  public DatasetStatistics(TenantConfiguration tenant, DataSourceBinding binding) {
    this.tenant = tenant;
    this.binding = binding;
  }

  /** A statistics object that derives nothing (no data source bound). */
  public static DatasetStatistics none() {
    return new DatasetStatistics(null, null);
  }

  /** The derived statistics: the triple count and the class and property partitions. */
  private record Stats(
      Long triples, List<Map<String, RDFTerm>> classes, List<Map<String, RDFTerm>> properties) {}

  /**
   * Adds the derived statistics to the dataset description model: {@code void:triples}, and a
   * {@code void:classPartition} and {@code void:propertyPartition} per entry. When the data source
   * fails or is absent, the model is left unchanged.
   */
  public void addTo(Model model, String datasetUri) {
    Stats computed = stats;
    if (computed == null) {
      computed = compute();
      stats = computed;
    }
    if (computed == null) {
      return;
    }
    Resource subject = model.createResource(datasetUri);
    Property triples = model.createProperty(VOID.getURI(), "triples");
    Property classPartition = model.createProperty(VOID.getURI(), "classPartition");
    Property propertyPartition = model.createProperty(VOID.getURI(), "propertyPartition");
    Property partitionClass = model.createProperty(VOID.getURI(), "class");
    Property partitionProperty = model.createProperty(VOID.getURI(), "property");
    Property entities = model.createProperty(VOID.getURI(), "entities");
    if (computed.triples() != null) {
      model.add(subject, triples, model.createTypedLiteral(computed.triples()));
    }
    Resource classPartitionType = model.createResource(VOID.getURI() + "ClassPartition");
    for (Map<String, RDFTerm> row : computed.classes()) {
      RDFTerm clazz = row.get("class");
      Long count = countOf(row.get("count"));
      if (clazz == null || count == null) {
        continue;
      }
      Resource partition = model.createResource();
      model.add(partition, RDF.type, classPartitionType);
      model.add(partition, partitionClass, toJenaTerm(model, clazz));
      model.add(partition, entities, model.createTypedLiteral(count));
      model.add(subject, classPartition, partition);
    }
    Resource propertyPartitionType = model.createResource(VOID.getURI() + "PropertyPartition");
    for (Map<String, RDFTerm> row : computed.properties()) {
      RDFTerm property = row.get("property");
      Long count = countOf(row.get("count"));
      if (property == null || count == null) {
        continue;
      }
      Resource partition = model.createResource();
      model.add(partition, RDF.type, propertyPartitionType);
      model.add(partition, partitionProperty, toJenaTerm(model, property));
      model.add(partition, triples, model.createTypedLiteral(count));
      model.add(subject, propertyPartition, partition);
    }
  }

  /** Queries the statistics once; {@code null} when the data source is absent or fails. */
  private Stats compute() {
    if (tenant == null || binding == null) {
      return null;
    }
    try {
      Long triples =
          countOf(
              select(TRIPLES_QUERY).stream().findFirst().map(row -> row.get("count")).orElse(null));
      List<Map<String, RDFTerm>> classes = select(CLASS_PARTITIONS_QUERY);
      List<Map<String, RDFTerm>> properties = select(PROPERTY_PARTITIONS_QUERY);
      return new Stats(triples, classes, properties);
    } catch (Exception e) {
      return null;
    }
  }

  /** Runs one policy-checked SELECT at the public access level, bounded by the binding. */
  private List<Map<String, RDFTerm>> select(String query) {
    QueryPolicy.check(tenant, query);
    QueryResult result =
        binding
            .queryPort()
            .execute(
                UserContext.of("anonymous", Set.of()),
                query,
                binding.timeout(),
                Math.min(MAX_PARTITIONS, binding.maxResults()));
    return result.form() == QueryResult.Form.SELECT ? result.rows() : List.of();
  }

  private static Long countOf(RDFTerm term) {
    if (term instanceof Literal literal) {
      try {
        return Long.parseLong(literal.getLexicalForm());
      } catch (NumberFormatException e) {
        return null;
      }
    }
    return null;
  }

  private static org.apache.jena.rdf.model.RDFNode toJenaTerm(Model model, RDFTerm term) {
    if (term instanceof org.apache.commons.rdf.api.IRI iri) {
      return model.createResource(iri.getIRIString());
    }
    if (term instanceof Literal literal) {
      return literal.getLanguageTag().isPresent()
          ? model.createLiteral(literal.getLexicalForm(), literal.getLanguageTag().get())
          : model.createLiteral(literal.getLexicalForm());
    }
    return model.createResource(term.ntriplesString());
  }
}
