package be.vlaanderen.omgeving.spiegel.adapter.in.rest.mapper;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.jena.rdf.model.Literal;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;

/**
 * Skolemizes the blank nodes of a published description (FR-URI-04, feature 040): every blank node
 * is replaced by a stable Skolem IRI of the form {@code {base}/.well-known/genid/{id}}, where the
 * id is the first 16 hex chars of the SHA-256 of the blank node's triples within the result.
 *
 * <p>The id is a hash of the blank node's <em>triples</em>, never of its label, so two identical
 * queries — which the store answers with fresh blank node labels every time — yield the same Skolem
 * IRIs. The hashed canonical form holds every statement of the result in which the blank node takes
 * part, as subject or as object, with the blank node itself marked by the direction of the
 * statement ({@code S …} / {@code O …}), every other blank node rendered by its own recursively
 * computed id, and a cycle in the blank node graph cut with a {@code _:} placeholder. IRIs render
 * as {@code <iri>}, literals as {@code "lexical"}, {@code "lexical"@lang} or {@code
 * "lexical"^^<datatype>} (an {@code xsd:string} datatype is left out, as RDF 1.1 identifies it with
 * the plain literal). The lines are sorted and joined before hashing, so the iteration order of the
 * model never reaches the id.
 *
 * <p>The IRI prefix is derived from the tenant's {@code genid} document endpoint (see {@link
 * #genidPrefixOf(TenantConfiguration)}), so every Skolem IRI SPieGeL publishes is dereferenceable
 * by configuration; a tenant without that endpoint publishes blank nodes as they are.
 */
public class Skolemizer {

  /** The well-known path under which a tenant publishes its Skolem IRIs (FR-URI-04). */
  public static final String GENID_PATH = "/.well-known/genid/";

  /** The length of a Skolem id: the first 16 hex chars of the SHA-256. */
  public static final int ID_LENGTH = 16;

  private static final String XSD_STRING = "http://www.w3.org/2001/XMLSchema#string";

  private final String genidPrefix;

  /**
   * @param genidPrefix the IRI prefix of the tenant's Skolem IRIs, e.g. {@code
   *     https://data.example.org/.well-known/genid/}; {@code null} when the tenant configures no
   *     {@code genid} document endpoint, in which case {@link #skolemize(Model)} returns the model
   *     untouched
   */
  public Skolemizer(String genidPrefix) {
    this.genidPrefix = genidPrefix;
  }

  /** The skolemizer of a tenant, derived from its {@code genid} document endpoint. */
  public static Skolemizer of(TenantConfiguration tenant) {
    return new Skolemizer(genidPrefixOf(tenant));
  }

  /**
   * The IRI prefix of a tenant's Skolem IRIs (FR-URI-04), derived from its {@code genid} document
   * endpoint: the endpoint's resource template — or its path template when it configures none —
   * with {@code {base}} filled in, up to and including the last {@code /} before the id variable,
   * e.g. {@code https://data.example.org/.well-known/genid/}. Because the prefix comes from the
   * very endpoint that serves the IRIs, every Skolem IRI SPieGeL publishes is dereferenceable by
   * configuration. Returns {@code null} when the tenant configures no such endpoint.
   */
  public static String genidPrefixOf(TenantConfiguration tenant) {
    for (EndpointConfiguration endpoint : tenant.endpoints()) {
      if (endpoint.kind() != EndpointConfiguration.Kind.DOCUMENT) {
        continue;
      }
      String path = endpoint.path();
      if (path == null || !path.startsWith(GENID_PATH)) {
        continue;
      }
      String template = endpoint.resource() != null ? endpoint.resource() : tenant.base() + path;
      String filled = template.replace("{base}", tenant.base().toString());
      int variable = filled.lastIndexOf('{');
      int slash = variable < 0 ? -1 : filled.lastIndexOf('/', variable);
      if (slash < 0) {
        continue;
      }
      return filled.substring(0, slash + 1);
    }
    return null;
  }

  /**
   * Replaces every blank node of the model with its Skolem IRI and returns the resulting model; the
   * given model is never modified. Without a {@code genid} endpoint, or when the model holds no
   * blank node, the model itself is returned.
   */
  public Model skolemize(Model model) {
    if (genidPrefix == null) {
      return model;
    }
    List<Statement> statements = model.listStatements().toList();
    // Index the statements by the blank nodes they mention, so a hash reads only its own node's
    // triples.
    Map<String, List<Statement>> byBlankNode = new HashMap<>();
    for (Statement statement : statements) {
      if (statement.getSubject().isAnon()) {
        byBlankNode
            .computeIfAbsent(labelOf(statement.getSubject()), key -> new ArrayList<>())
            .add(statement);
      }
      if (statement.getObject().isAnon()) {
        byBlankNode
            .computeIfAbsent(labelOf(statement.getObject().asResource()), key -> new ArrayList<>())
            .add(statement);
      }
    }
    if (byBlankNode.isEmpty()) {
      return model;
    }
    // Each id is a pure function of the blank node's triples within the result: every top-level
    // computation starts from a fresh recursion stack, so the iteration order above cannot reach
    // the ids.
    Map<String, String> ids = new HashMap<>();
    for (String label : byBlankNode.keySet()) {
      Set<String> stack = new HashSet<>();
      stack.add(label);
      ids.put(label, idOf(label, byBlankNode, stack));
    }
    Model skolemized = ModelFactory.createDefaultModel();
    skolemized.setNsPrefixes(model.getNsPrefixMap());
    for (Statement statement : statements) {
      skolemized.add(
          copy(statement.getSubject(), ids, skolemized),
          skolemized.createProperty(statement.getPredicate().getURI()),
          copy(statement.getObject(), ids, skolemized));
    }
    return skolemized;
  }

  /** The subject or object of a statement in the skolemized model. */
  private Resource copy(Resource resource, Map<String, String> ids, Model target) {
    if (resource.isAnon()) {
      return target.createResource(genidPrefix + ids.get(labelOf(resource)));
    }
    return target.createResource(resource.getURI());
  }

  /** The object of a statement in the skolemized model. */
  private RDFNode copy(RDFNode node, Map<String, String> ids, Model target) {
    if (node.isAnon()) {
      return target.createResource(genidPrefix + ids.get(labelOf(node.asResource())));
    }
    if (node.isLiteral()) {
      Literal literal = node.asLiteral();
      if (literal.getLanguage() != null && !literal.getLanguage().isEmpty()) {
        return target.createLiteral(literal.getLexicalForm(), literal.getLanguage());
      }
      if (literal.getDatatypeURI() == null) {
        return target.createLiteral(literal.getLexicalForm());
      }
      return target.createTypedLiteral(literal.getLexicalForm(), literal.getDatatypeURI());
    }
    return target.createResource(node.asResource().getURI());
  }

  /**
   * The Skolem id of one blank node: the first {@value #ID_LENGTH} hex chars of the SHA-256 of its
   * canonical triples. The recursion stack holds the labels on the path from the node the hash
   * started from, so a cycle is cut with a placeholder instead of recursing forever.
   */
  private String idOf(String label, Map<String, List<Statement>> byBlankNode, Set<String> stack) {
    List<String> lines = new ArrayList<>();
    for (Statement statement : byBlankNode.get(label)) {
      if (statement.getSubject().isAnon() && labelOf(statement.getSubject()).equals(label)) {
        lines.add(
            "S <"
                + statement.getPredicate().getURI()
                + "> "
                + repr(statement.getObject(), byBlankNode, stack));
      }
      if (statement.getObject().isAnon()
          && labelOf(statement.getObject().asResource()).equals(label)) {
        lines.add(
            "O "
                + repr(statement.getSubject(), byBlankNode, stack)
                + " <"
                + statement.getPredicate().getURI()
                + ">");
      }
    }
    Collections.sort(lines);
    return sha256(String.join("\n", lines)).substring(0, ID_LENGTH);
  }

  /**
   * The canonical rendering of a term inside a hash: an IRI as {@code <iri>}, a literal as {@code
   * "lexical"} with its language or datatype, another blank node by its own recursively computed id
   * — or as {@code _:} when it is already on the recursion stack (a cycle).
   */
  private String repr(RDFNode node, Map<String, List<Statement>> byBlankNode, Set<String> stack) {
    if (node.isAnon()) {
      String label = labelOf(node.asResource());
      if (!stack.add(label)) {
        return "_:";
      }
      try {
        return "genid:" + idOf(label, byBlankNode, stack);
      } finally {
        stack.remove(label);
      }
    }
    if (node.isLiteral()) {
      Literal literal = node.asLiteral();
      StringBuilder repr =
          new StringBuilder("\"").append(escape(literal.getLexicalForm())).append("\"");
      if (literal.getLanguage() != null && !literal.getLanguage().isEmpty()) {
        repr.append("@").append(literal.getLanguage());
      } else if (literal.getDatatypeURI() != null && !XSD_STRING.equals(literal.getDatatypeURI())) {
        repr.append("^^<").append(literal.getDatatypeURI()).append(">");
      }
      return repr.toString();
    }
    return "<" + node.asResource().getURI() + ">";
  }

  private static String labelOf(Resource resource) {
    return resource.getId().getLabelString();
  }

  private static String escape(String lexicalForm) {
    return lexicalForm
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r");
  }

  private static String sha256(String content) {
    try {
      byte[] hash =
          MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
      StringBuilder hex = new StringBuilder();
      for (byte b : hash) {
        hex.append(String.format("%02x", b));
      }
      return hex.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available", e);
    }
  }
}
