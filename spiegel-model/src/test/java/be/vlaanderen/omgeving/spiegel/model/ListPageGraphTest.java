package be.vlaanderen.omgeving.spiegel.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import org.apache.commons.rdf.api.BlankNodeOrIRI;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.api.Triple;
import org.junit.jupiter.api.Test;

/** Tests of the explicit list-page member-order carrier. */
class ListPageGraphTest {

  @Test
  void delegateMethodsPassThrough() throws Exception {
    Graph delegate = mock(Graph.class);
    Triple triple = mock(Triple.class);
    BlankNodeOrIRI subject = mock(BlankNodeOrIRI.class);
    IRI predicate = mock(IRI.class);
    RDFTerm object = mock(RDFTerm.class);
    when(delegate.size()).thenReturn(2L);
    when(delegate.contains(triple)).thenReturn(true);
    when(delegate.contains(subject, predicate, object)).thenReturn(true);
    ListPageGraph graph = new ListPageGraph(delegate, List.of());

    graph.add(triple);
    graph.add(subject, predicate, object);
    assertThat(graph.contains(triple)).isTrue();
    assertThat(graph.contains(subject, predicate, object)).isTrue();
    graph.remove(triple);
    graph.remove(subject, predicate, object);
    graph.clear();
    assertThat(graph.size()).isEqualTo(2L);
    graph.stream();
    graph.stream(subject, predicate, object);
    graph.getTriples();
    graph.getTriples(subject, predicate, object);
    graph.iterate();
    graph.iterate(subject, predicate, object);
    graph.close();

    verify(delegate).add(triple);
    verify(delegate).add(subject, predicate, object);
    verify(delegate).contains(triple);
    verify(delegate).contains(subject, predicate, object);
    verify(delegate).remove(triple);
    verify(delegate).remove(subject, predicate, object);
    verify(delegate).clear();
    verify(delegate).size();
    verify(delegate).stream();
    verify(delegate).stream(subject, predicate, object);
    verify(delegate).getTriples();
    verify(delegate).getTriples(subject, predicate, object);
    verify(delegate).iterate();
    verify(delegate).iterate(subject, predicate, object);
    verify(delegate).close();
  }

  @Test
  void memberOrderIsDeduplicatedAndImmutable() {
    List<String> source =
        new ArrayList<>(
            List.of(
                "https://example.org/c",
                "https://example.org/a",
                "https://example.org/c",
                "https://example.org/b"));
    ListPageGraph graph = new ListPageGraph(mock(Graph.class), source);
    source.add("https://example.org/later");

    assertThat(graph.memberOrder())
        .containsExactly("https://example.org/c", "https://example.org/a", "https://example.org/b");
    assertThatThrownBy(() -> graph.memberOrder().add("https://example.org/d"))
        .isInstanceOf(UnsupportedOperationException.class);
  }
}
