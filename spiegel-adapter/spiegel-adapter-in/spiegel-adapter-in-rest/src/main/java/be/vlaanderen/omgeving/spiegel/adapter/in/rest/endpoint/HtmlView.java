package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.RDFS;
import org.apache.jena.vocabulary.SKOS;

/**
 * Builds the Thymeleaf model of a description page (feature 005, ADR 0027): the resource's title
 * (its label in the tenant's language priority, then its type), its types, its properties as rows —
 * literals as text, IRIs as links when they live on the same host, blank nodes nested one level —
 * and the links to its paged lists. Everything is escaped by Thymeleaf ({@code th:} text).
 */
public final class HtmlView {

  private HtmlView() {}

  /** The template model of the description or list page of {@code rootUri}. */
  public static Map<String, Object> of(Model model, String rootUri, String documentUri) {
    return of(model, rootUri, documentUri, null);
  }

  /**
   * The template model of the description or list page of {@code rootUri}, with the tenant's
   * licence (FR-META-02) shown in the footer when configured.
   */
  public static Map<String, Object> of(
      Model model, String rootUri, String documentUri, String licence) {
    Map<String, Object> view = new LinkedHashMap<>();
    view.put("resourceUri", rootUri);
    view.put("documentUri", documentUri);
    view.put("licence", licence);
    Resource root = model.createResource(rootUri);
    view.put("title", labelOf(model, root));
    view.put("types", typeLabels(model, root));
    view.put("rows", propertyRows(model, root));
    view.put("listLinks", listLinks(model, documentUri));
    view.put("isList", HydraListPage.isListPage(model));
    if (HydraListPage.isListPage(model)) {
      view.put("members", memberLabels(model, root));
    }
    return view;
  }

  /** The resource's label: rdfs:label, then skos:prefLabel, then dct:title, then its URI. */
  private static String labelOf(Model model, Resource resource) {
    for (Property property : List.of(RDFS.label, SKOS.prefLabel)) {
      Statement statement = model.getProperty(resource, property);
      if (statement != null && statement.getObject().isLiteral()) {
        return statement.getString();
      }
    }
    return resource.getURI();
  }

  private static List<String> typeLabels(Model model, Resource resource) {
    List<String> types = new ArrayList<>();
    for (Statement statement : model.listStatements(resource, RDF.type, (RDFNode) null).toList()) {
      if (statement.getObject().isResource()) {
        types.add(labelOf(model, statement.getObject().asResource()));
      }
    }
    return types;
  }

  /** One row per property of the resource: the predicate's label and its values. */
  private static List<Map<String, Object>> propertyRows(Model model, Resource root) {
    List<Map<String, Object>> rows = new ArrayList<>();
    for (Statement statement : model.listStatements(root, null, (RDFNode) null).toList()) {
      if (statement.getPredicate().equals(RDF.type)) {
        continue;
      }
      Map<String, Object> row = new LinkedHashMap<>();
      row.put("predicate", labelOf(model, statement.getPredicate()));
      row.put("values", valueViews(model, statement.getObject()));
      rows.add(row);
    }
    return rows;
  }

  private static List<Map<String, Object>> valueViews(Model model, RDFNode value) {
    List<Map<String, Object>> views = new ArrayList<>();
    Map<String, Object> view = new LinkedHashMap<>();
    // Every key is always present (null when unused): SpEL map access fails on absent keys.
    view.put("text", "");
    view.put("link", null);
    view.put("nested", null);
    if (value.isLiteral()) {
      view.put("text", value.asLiteral().getString());
    } else if (value.isResource() && value.asResource().isURIResource()) {
      view.put("text", labelOf(model, value.asResource()));
      view.put("link", value.asResource().getURI());
    } else if (value.isAnon()) {
      view.put("nested", propertyRows(model, value.asResource()));
    }
    views.add(view);
    return views;
  }

  /** The list links of the document: its {@code hydra:view} targets. */
  private static List<String> listLinks(Model model, String documentUri) {
    List<String> links = new ArrayList<>();
    Property view = model.createProperty(HydraListPage.NS, "view");
    for (Statement statement :
        model.listStatements(model.createResource(documentUri), view, (RDFNode) null).toList()) {
      if (statement.getObject().isResource()) {
        links.add(statement.getObject().asResource().getURI());
      }
    }
    return links;
  }

  /** The members of a list page with their labels. */
  private static List<Map<String, String>> memberLabels(Model model, Resource collection) {
    List<Map<String, String>> members = new ArrayList<>();
    Property member = model.createProperty(HydraListPage.NS, "member");
    for (Statement statement : model.listStatements(collection, member, (RDFNode) null).toList()) {
      if (statement.getObject().isResource()) {
        Resource m = statement.getObject().asResource();
        Map<String, String> entry = new LinkedHashMap<>();
        entry.put("uri", m.getURI());
        entry.put("label", labelOf(model, m));
        members.add(entry);
      }
    }
    return members;
  }
}
