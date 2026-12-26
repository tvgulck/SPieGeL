package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.jena.rdf.model.Literal;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;

/**
 * The labels of terms of external vocabularies (FR-HTML-11, ADR 0021): reviewed extracts of
 * external vocabularies, configured per tenant as classpath resources ({@code label-sources.files},
 * e.g. {@code vocabularies/dcterms.ttl}). The extracts are parsed once when a handler is
 * constructed and cached per list of files, so looking up a label needs no query; vocabularies are
 * never fetched from the web while a request is handled (NFR-SEC-06). An extract holds per term its
 * labels ({@code rdfs:label}, {@code skos:prefLabel}, {@code dct:title}); the label shown follows
 * the tenant's language priority (FR-HTML-12). Shared labels serve presentation only: they are
 * never added to the RDF responses (ADR 0021, decision 8).
 */
public final class VocabularyLabels {

  /** The label properties read from an extract, as IRI strings (ADR 0021, decision 4). */
  private static final List<String> LABEL_PROPERTIES =
      List.of(
          "http://www.w3.org/2000/01/rdf-schema#label",
          "http://www.w3.org/2004/02/skos/core#prefLabel",
          "http://purl.org/dc/terms/title");

  /**
   * The parsed extracts, cached per label-source configuration. The cache is keyed by the whole
   * {@link TenantConfiguration.LabelSources} value (vocabulary and cross-domain files), so two
   * configurations that differ in either group never share an index. It never reloads: within one
   * application start the classpath is immutable, and a refresh lands at a new start (the
   * restart-only contract of AC-2.5), which starts a new JVM with an empty cache.
   */
  private static final Map<TenantConfiguration.LabelSources, VocabularyLabels> CACHE =
      new ConcurrentHashMap<>();

  private final Map<String, List<Label>> labelsByIri;

  private VocabularyLabels(Map<String, List<Label>> labelsByIri) {
    this.labelsByIri = labelsByIri;
  }

  /** One label of a term: its text and its language tag (empty when the label is untagged). */
  public record Label(String text, String language) {}

  /** No extracts configured: every lookup comes up empty. */
  public static VocabularyLabels empty() {
    return new VocabularyLabels(Map.of());
  }

  /**
   * The labels of the tenant's configured extracts, loaded once and cached per label-source
   * configuration. A missing file fails the boot, like a missing example query file.
   */
  public static VocabularyLabels load(TenantConfiguration.LabelSources sources) {
    if (sources == null || (sources.files().isEmpty() && sources.crossDomainFiles().isEmpty())) {
      return empty();
    }
    return CACHE.computeIfAbsent(sources, VocabularyLabels::parse);
  }

  /**
   * Parses the extracts into an index of term IRI to its labels: the vocabulary extracts first,
   * then the cross-domain extracts, each group in configured order (ADR 0122, decision 1: the two
   * groups hold disjoint namespaces, so their relative order is immaterial; within a group the
   * configured order decides which label wins a language-priority tie).
   */
  private static VocabularyLabels parse(TenantConfiguration.LabelSources sources) {
    Map<String, List<Label>> index = new HashMap<>();
    List<String> files = new ArrayList<>(sources.files());
    files.addAll(sources.crossDomainFiles());
    for (String file : files) {
      Model model = ModelFactory.createDefaultModel();
      try (InputStream input = VocabularyLabels.class.getClassLoader().getResourceAsStream(file)) {
        if (input == null) {
          throw new IllegalStateException("Vocabulary extract not found on the classpath: " + file);
        }
        RDFDataMgr.read(model, input, Lang.TURTLE);
      } catch (IOException exception) {
        throw new UncheckedIOException("Cannot read vocabulary extract " + file, exception);
      }
      for (String property : LABEL_PROPERTIES) {
        Property predicate = model.createProperty(property);
        for (Statement statement : model.listStatements(null, predicate, (RDFNode) null).toList()) {
          if (statement.getSubject().isURIResource() && statement.getObject().isLiteral()) {
            Literal literal = statement.getObject().asLiteral();
            index
                .computeIfAbsent(statement.getSubject().getURI(), key -> new ArrayList<>())
                .add(new Label(literal.getString(), literal.getLanguage()));
          }
        }
      }
    }
    return new VocabularyLabels(index);
  }

  /**
   * The best label of the term by the tenant's language priority (FR-HTML-10/12): the label whose
   * language tag comes first in {@code priority} wins, an untagged label comes after all
   * prioritised ones, any other label after that; {@code null} when the extracts know no label of
   * the term.
   */
  public String label(String iri, List<String> priority) {
    List<Label> labels = labelsByIri.get(iri);
    if (labels == null) {
      return null;
    }
    Label best = null;
    int bestRank = Integer.MAX_VALUE;
    for (Label label : labels) {
      int rank = HtmlView.rankOf(label.language(), priority);
      if (rank < bestRank) {
        best = label;
        bestRank = rank;
      }
    }
    return best != null ? best.text() : null;
  }
}
