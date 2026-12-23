package be.vlaanderen.omgeving.spiegel.adapter.in.rest.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.net.URI;
import java.util.List;
import java.util.regex.Pattern;
import org.apache.jena.rdf.model.AnonId;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.junit.jupiter.api.Test;

/**
 * Feature 040 (FR-URI-04): the blank nodes of a published description are replaced by stable Skolem
 * IRIs of the form {@code {base}/.well-known/genid/{id}}, the id the first 16 hex chars of the
 * SHA-256 of the blank node's triples within the result.
 */
class SkolemizerTest {

  private static final String BASE = "https://data.example.org";
  private static final String PREFIX = BASE + "/.well-known/genid/";
  private static final Pattern GENID_IRI = Pattern.compile(Pattern.quote(PREFIX) + "[0-9a-f]{16}");

  private final Skolemizer skolemizer = new Skolemizer(PREFIX);

  /**
   * The structure every stability test uses: a resource with one property whose object is a blank
   * node with a literal of its own. The blank node label is a parameter, because the store answers
   * two identical queries with fresh labels every time.
   */
  private static Model structure(String label) {
    Model model = ModelFactory.createDefaultModel();
    Resource blank = model.createResource(AnonId.create(label));
    model.add(model.createResource(BASE + "/id/x"), model.createProperty(BASE + "/ns/p"), blank);
    model.add(blank, model.createProperty(BASE + "/ns/q"), model.createLiteral("value"));
    return model;
  }

  /** The single Skolem IRI of a skolemized model. */
  private static String genidIriOf(Model model) {
    List<String> iris =
        model.listStatements().toList().stream()
            .flatMap(
                statement ->
                    java.util.stream.Stream.of(statement.getSubject(), statement.getObject()))
            .filter(RDFNode::isURIResource)
            .map(node -> node.asResource().getURI())
            .filter(uri -> uri.startsWith(PREFIX))
            .distinct()
            .toList();
    assertThat(iris).hasSize(1);
    return iris.get(0);
  }

  @Test
  void blankNodesBecomeGenidIrisAndNoBlankNodeRemains() {
    Model result = skolemizer.skolemize(structure("b1"));

    assertThat(
            result.listStatements().toList().stream()
                .flatMap(
                    statement ->
                        java.util.stream.Stream.of(statement.getSubject(), statement.getObject()))
                .filter(RDFNode::isAnon))
        .isEmpty();
    assertThat(genidIriOf(result)).matches(GENID_IRI);
    // The rest of the description is untouched.
    assertThat(
            result.contains(
                result.createResource(BASE + "/id/x"),
                result.createProperty(BASE + "/ns/p"),
                result.createResource(genidIriOf(result))))
        .isTrue();
  }

  @Test
  void theIdIsTheFirst16HexCharsOfTheSha256OfTheCanonicalTriples() {
    // The canonical form of the blank node of {@link #structure(String)} is the sorted pair of
    // lines "O <…/id/x> <…/ns/p>" and "S <…/ns/q> \"value\"", joined by a newline; this test pins
    // the resulting id, so a change of the canonical form is a deliberate decision.
    assertThat(genidIriOf(skolemizer.skolemize(structure("b1"))))
        .isEqualTo(PREFIX + "909533b6ce619d21");
  }

  @Test
  void twoIdenticalQueriesWithFreshBlankNodeLabelsYieldTheSameSkolemIri() {
    String first = genidIriOf(skolemizer.skolemize(structure("b1")));
    String second = genidIriOf(skolemizer.skolemize(structure("another-label-7f3a")));

    assertThat(first).isEqualTo(second);
  }

  @Test
  void aDifferentStructureYieldsADifferentSkolemIri() {
    Model other = structure("b1");
    other.add(
        other.createResource(AnonId.create("b1")),
        other.createProperty(BASE + "/ns/q"),
        other.createLiteral("changed"));

    assertThat(genidIriOf(skolemizer.skolemize(other)))
        .isNotEqualTo(genidIriOf(skolemizer.skolemize(structure("b1"))));
  }

  @Test
  void nestedBlankNodesAreHashedByTheirOwnIdAndRemainStable() {
    List<String> first = genidIrisOf(skolemizer.skolemize(nested("b1", "b2")));
    List<String> second = genidIrisOf(skolemizer.skolemize(nested("x9", "y8")));

    // Two blank nodes, two distinct ids, and the same ids whatever the labels.
    assertThat(first).hasSize(2);
    assertThat(first).isEqualTo(second);
  }

  /** A blank node whose only triple points to another blank node with a literal. */
  private static Model nested(String outer, String inner) {
    Model model = ModelFactory.createDefaultModel();
    Resource outerNode = model.createResource(AnonId.create(outer));
    Resource innerNode = model.createResource(AnonId.create(inner));
    model.add(
        model.createResource(BASE + "/id/x"), model.createProperty(BASE + "/ns/p"), outerNode);
    model.add(outerNode, model.createProperty(BASE + "/ns/n"), innerNode);
    model.add(innerNode, model.createProperty(BASE + "/ns/q"), model.createLiteral("value"));
    return model;
  }

  @Test
  void aCycleInTheBlankNodeGraphIsCutAndStaysStable() {
    Model first = cycle("b1", "b2");
    Model second = cycle("y2", "x1");

    assertThat(genidIrisOf(skolemizer.skolemize(first)))
        .isEqualTo(genidIrisOf(skolemizer.skolemize(second)));
  }

  /** Two blank nodes that point at each other. */
  private static Model cycle(String first, String second) {
    Model model = ModelFactory.createDefaultModel();
    Resource a = model.createResource(AnonId.create(first));
    Resource b = model.createResource(AnonId.create(second));
    model.add(a, model.createProperty(BASE + "/ns/p"), b);
    model.add(b, model.createProperty(BASE + "/ns/p"), a);
    return model;
  }

  private static List<String> genidIrisOf(Model model) {
    return model.listStatements().toList().stream()
        .flatMap(
            statement -> java.util.stream.Stream.of(statement.getSubject(), statement.getObject()))
        .filter(RDFNode::isURIResource)
        .map(node -> node.asResource().getURI())
        .filter(uri -> uri.startsWith(PREFIX))
        .distinct()
        .sorted()
        .toList();
  }

  @Test
  void withoutAGenidEndpointTheModelIsReturnedUntouched() {
    Skolemizer disabled = new Skolemizer(null);
    Model model = structure("b1");

    assertThat(disabled.skolemize(model)).isSameAs(model);
  }

  @Test
  void aModelWithoutBlankNodesIsReturnedUntouched() {
    Model model = ModelFactory.createDefaultModel();
    model.add(
        model.createResource(BASE + "/id/x"),
        model.createProperty(BASE + "/ns/p"),
        model.createLiteral("value"));

    assertThat(skolemizer.skolemize(model)).isSameAs(model);
  }

  @Test
  void thePrefixIsDerivedFromTheTenantsGenidDocumentEndpoint() {
    TenantConfiguration tenant =
        new TenantConfiguration(
            "example",
            URI.create(BASE),
            "data.example.org",
            null,
            List.of(
                new EndpointConfiguration(
                    EndpointConfiguration.Kind.DOCUMENT,
                    "/.well-known/genid/{id}",
                    null,
                    0,
                    "{base}/.well-known/genid/{id}")),
            null);

    assertThat(Skolemizer.genidPrefixOf(tenant)).isEqualTo(PREFIX);
  }

  @Test
  void thePrefixFallsBackToThePathTemplateAndIsNullWithoutAGenidEndpoint() {
    TenantConfiguration withoutResource =
        new TenantConfiguration(
            "example",
            URI.create(BASE),
            "data.example.org",
            null,
            List.of(
                new EndpointConfiguration(
                    EndpointConfiguration.Kind.DOCUMENT, "/.well-known/genid/{id}", null, 0, null)),
            null);
    TenantConfiguration withoutGenid =
        new TenantConfiguration(
            "example",
            URI.create(BASE),
            "data.example.org",
            null,
            List.of(
                new EndpointConfiguration(
                    EndpointConfiguration.Kind.DOCUMENT, "/doc/{id}", null, 0, "{base}/id/{id}")),
            null);

    assertThat(Skolemizer.genidPrefixOf(withoutResource)).isEqualTo(PREFIX);
    assertThat(Skolemizer.genidPrefixOf(withoutGenid)).isNull();
  }
}
