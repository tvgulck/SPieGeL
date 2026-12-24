package be.vlaanderen.omgeving.spiegel.model;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.apache.commons.rdf.api.BlankNodeOrIRI;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.api.Triple;

/**
 * A graph of one list page together with the explicit emission order of its named member IRIs.
 *
 * <p>The delegate remains the plain graph produced by the existing mapper; its iteration order is
 * not an emission-order contract. The order travels only in {@link #memberOrder()}, deduplicated
 * keeping first occurrence and immutable. Blank nodes and literals are not named IRIs and therefore
 * do not belong in that list.
 */
public final class ListPageGraph implements Graph {

  private final Graph delegate;
  private final List<String> memberOrder;

  /**
   * Wraps a page graph and its named-IRI member order.
   *
   * @param delegate the page graph, produced by the unchanged mapper chain
   * @param memberOrder named member IRIs in emission order; duplicates keep their first position
   */
  public ListPageGraph(Graph delegate, List<String> memberOrder) {
    this.delegate = Objects.requireNonNull(delegate, "delegate");
    this.memberOrder =
        List.copyOf(new LinkedHashSet<>(Objects.requireNonNull(memberOrder, "memberOrder")));
  }

  /** The immutable, deduplicated named-IRI member order, keeping first occurrence. */
  public List<String> memberOrder() {
    return memberOrder;
  }

  @Override
  public void add(Triple triple) {
    delegate.add(triple);
  }

  @Override
  public void add(BlankNodeOrIRI subject, IRI predicate, RDFTerm object) {
    delegate.add(subject, predicate, object);
  }

  @Override
  public boolean contains(Triple triple) {
    return delegate.contains(triple);
  }

  @Override
  public boolean contains(BlankNodeOrIRI subject, IRI predicate, RDFTerm object) {
    return delegate.contains(subject, predicate, object);
  }

  @Override
  public void remove(Triple triple) {
    delegate.remove(triple);
  }

  @Override
  public void remove(BlankNodeOrIRI subject, IRI predicate, RDFTerm object) {
    delegate.remove(subject, predicate, object);
  }

  @Override
  public void clear() {
    delegate.clear();
  }

  @Override
  public long size() {
    return delegate.size();
  }

  @Override
  public Stream<? extends Triple> stream() {
    return delegate.stream();
  }

  @Override
  public Stream<? extends Triple> stream(BlankNodeOrIRI subject, IRI predicate, RDFTerm object) {
    return delegate.stream(subject, predicate, object);
  }

  @Override
  public Stream<? extends Triple> getTriples() {
    return delegate.getTriples();
  }

  @Override
  public Stream<? extends Triple> getTriples(
      BlankNodeOrIRI subject, IRI predicate, RDFTerm object) {
    return delegate.getTriples(subject, predicate, object);
  }

  @Override
  public Iterable<Triple> iterate() {
    return delegate.iterate();
  }

  @Override
  public Iterable<Triple> iterate(BlankNodeOrIRI subject, IRI predicate, RDFTerm object) {
    return delegate.iterate(subject, predicate, object);
  }

  @Override
  public void close() throws Exception {
    delegate.close();
  }
}
