package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.vocabulary.DCAT;
import org.apache.jena.vocabulary.DCTerms;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.RDFS;
import org.apache.jena.vocabulary.SKOS;
import tools.jackson.databind.ObjectMapper;

/**
 * The machine-readable form of an HTML page (FR-HTML-04): the subject IRI in the markup ({@code
 * about}), a {@code <link rel="alternate">} per RDF representation, and the description embedded as
 * JSON-LD in a {@code <script type="application/ld+json">} block, so scripts, browser extensions
 * and search engines can use the data without reading the visible text.
 *
 * <p>Next to that domain-owned block, every page carries the findability blocks of FR-HTML-17 (ADR
 * 0019, decisions 6 and 7): the Open Graph tags that link previews read, and a separate schema.org
 * JSON-LD block that search engines understand.
 */
public final class HtmlEmbed {

  /** The {@code @context} of every schema.org block (FR-HTML-17). */
  private static final String SCHEMA_ORG_CONTEXT = "https://schema.org";

  /** The writer of the schema.org block, a plain JSON object built per page. */
  private static final ObjectMapper JSON = new ObjectMapper();

  private HtmlEmbed() {}

  /**
   * Adds {@code subjectUri}, {@code alternates} (one {@code {type, href}} per offered format,
   * including the HTML page itself) and {@code jsonld} (the model serialised as JSON-LD, safe to
   * embed in a script element) to the template view.
   */
  public static void enrich(
      Map<String, Object> view,
      Model model,
      HttpServletRequest request,
      String subjectUri,
      TenantConfiguration tenant) {
    enrich(view, model, request, subjectUri, tenant, List.of());
  }

  /**
   * Adds {@code subjectUri}, {@code alternates} (one {@code {type, href}} per offered format,
   * including the HTML page itself, then the {@code extraAlternates}) and {@code jsonld} (the model
   * serialised as JSON-LD, safe to embed in a script element) to the template view.
   *
   * <p>Feature 036 (FR-HTML-13): {@code extraAlternates} carries the tenant's distribution rules
   * that match the described resource and configure a media type, each as a {@code {type, href}}
   * pair, so the page's head links to the other distributions of the same thing with {@code <link
   * rel="alternate">} (ADR 0019).
   */
  public static void enrich(
      Map<String, Object> view,
      Model model,
      HttpServletRequest request,
      String subjectUri,
      TenantConfiguration tenant,
      List<Map<String, String>> extraAlternates) {
    view.put("subjectUri", subjectUri);
    // FR-HTML-16: every page names its canonical URL.
    view.put("canonicalUri", tenant.base() + request.getRequestURI());
    List<Map<String, String>> alternates = new ArrayList<>();
    String base = tenant.base() + request.getRequestURI();
    for (RdfFormat format : RdfFormat.values()) {
      Map<String, String> alternate = new LinkedHashMap<>();
      alternate.put("type", format.mediaType().toString());
      alternate.put("href", base + format.suffix());
      alternates.add(alternate);
    }
    Map<String, String> html = new LinkedHashMap<>();
    html.put("type", ContentNegotiator.HTML_MEDIA_TYPE.toString());
    html.put("href", base + "." + ContentNegotiator.HTML_TOKEN);
    alternates.add(html);
    alternates.addAll(extraAlternates);
    view.put("alternates", alternates);
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    RDFDataMgr.write(buffer, model, Lang.JSONLD);
    // Escape "</" so a literal can never close the script element early.
    String jsonLd = new String(buffer.toByteArray(), StandardCharsets.UTF_8).replace("</", "<\\/");
    view.put("jsonld", jsonLd);
  }

  /**
   * Adds the findability blocks of FR-HTML-17 (ADR 0019, decisions 6 and 7) to the template view:
   * {@code ogTags}, a map with {@code og:title}, {@code og:description}, {@code og:url} and {@code
   * og:type} for link previews, and {@code schemaOrgJson}, a schema.org JSON-LD block rendered as a
   * second {@code <script type="application/ld+json">} element with its own id, next to the
   * domain's own embed. The domain JSON-LD embed of {@link #enrich} stays untouched.
   *
   * <p>The schema.org block is translated from the described resource's types, following the fixed
   * table of ADR 0019 decision 6: a {@code dcat:Dataset} becomes a {@code schema:Dataset} and a
   * {@code dcat:Catalog} a {@code schema:DataCatalog} (name, description, url, identifier,
   * licence), a {@code skos:Concept} a {@code schema:DefinedTerm} (with {@code inDefinedTermSet}
   * from its {@code skos:inScheme}) and a {@code skos:ConceptScheme} a {@code
   * schema:DefinedTermSet}; every other resource gets a generic block with {@code name}, {@code
   * description}, {@code url} and {@code identifier} (its own URI).
   *
   * @param view the template view; its {@code title} and {@code description}, when present, win
   *     over the labels and {@code dct:description} of the model
   * @param model the description the page renders
   * @param request the incoming request, for the canonical URL ({@code og:url} and {@code url})
   * @param subjectUri the URI of the described resource in {@code model}; the schema.org {@code
   *     identifier}
   * @param tenant the tenant, for the canonical URL
   * @param ogType the Open Graph type of the page, e.g. {@code website} or {@code article}
   */
  public static void enrichFindability(
      Map<String, Object> view,
      Model model,
      HttpServletRequest request,
      String subjectUri,
      TenantConfiguration tenant,
      String ogType) {
    Resource subject = model.createResource(subjectUri);
    String title = titleOf(view, subject, subjectUri);
    String description = descriptionOf(view, subject);
    String canonicalUri = tenant.base() + request.getRequestURI();
    Map<String, String> ogTags = new LinkedHashMap<>();
    ogTags.put("og:title", title);
    // og:description is always present: without a description the title serves as the summary.
    ogTags.put("og:description", description != null ? description : title);
    ogTags.put("og:url", canonicalUri);
    ogTags.put("og:type", ogType);
    view.put("ogTags", ogTags);
    view.put(
        "schemaOrgJson",
        schemaOrgJson(model, subject, subjectUri, canonicalUri, title, description));
  }

  /**
   * The title of the page: the view's {@code title} when present, else the resource's label ({@code
   * rdfs:label}, then {@code skos:prefLabel}, then {@code dct:title}), else its URI.
   */
  private static String titleOf(Map<String, Object> view, Resource subject, String subjectUri) {
    if (view.get("title") instanceof String title && !title.isBlank()) {
      return title;
    }
    for (Property property : List.of(RDFS.label, SKOS.prefLabel, DCTerms.title)) {
      Statement label = subject.getProperty(property);
      if (label != null && label.getObject().isLiteral()) {
        return label.getString();
      }
    }
    return subjectUri;
  }

  /**
   * The description of the page: the view's {@code description} when present, else the resource's
   * {@code dct:description}; {@code null} when there is none.
   */
  private static String descriptionOf(Map<String, Object> view, Resource subject) {
    if (view.get("description") instanceof String description && !description.isBlank()) {
      return description;
    }
    Statement description = subject.getProperty(DCTerms.description);
    return description != null && description.getObject().isLiteral()
        ? description.getString()
        : null;
  }

  /**
   * The schema.org block of the page as a JSON string, translated from the described resource's
   * types (ADR 0019, decision 6), with {@code </} escaped so a literal can never close the script
   * element early.
   */
  private static String schemaOrgJson(
      Model model,
      Resource subject,
      String subjectUri,
      String canonicalUri,
      String title,
      String description) {
    Map<String, Object> json = new LinkedHashMap<>();
    json.put("@context", SCHEMA_ORG_CONTEXT);
    String type = null;
    if (model.contains(subject, RDF.type, DCAT.Dataset)) {
      type = "Dataset";
    } else if (model.contains(subject, RDF.type, DCAT.Catalog)) {
      type = "DataCatalog";
    } else if (model.contains(subject, RDF.type, SKOS.Concept)) {
      type = "DefinedTerm";
    } else if (model.contains(subject, RDF.type, SKOS.ConceptScheme)) {
      type = "DefinedTermSet";
    }
    if (type != null) {
      json.put("@type", type);
    }
    json.put("name", title);
    if (description != null) {
      json.put("description", description);
    }
    json.put("url", canonicalUri);
    json.put("identifier", subjectUri);
    if ("Dataset".equals(type) || "DataCatalog".equals(type)) {
      // DCAT 3 mapping: dct:license becomes schema:license.
      Statement licence = subject.getProperty(DCTerms.license);
      if (licence != null && licence.getObject().isResource()) {
        json.put("license", licence.getObject().asResource().getURI());
      }
    }
    if ("DefinedTerm".equals(type)) {
      // A concept points at its scheme: skos:inScheme becomes schema:inDefinedTermSet.
      Statement inScheme = subject.getProperty(SKOS.inScheme);
      if (inScheme != null && inScheme.getObject().isResource()) {
        json.put("inDefinedTermSet", inScheme.getObject().asResource().getURI());
      }
    }
    // Escape "</" so a literal can never close the script element early.
    return JSON.writeValueAsString(json).replace("</", "<\\/");
  }
}
