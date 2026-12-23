package be.vlaanderen.omgeving.spiegel.adapter.out.xml;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;

/**
 * Tests of the threshold-based reading of an XML data source (feature 080, FR-DS-02, phase 2,
 * mirroring the CSV source of feature 065, ADR 0093): a file at or below the in-memory record
 * threshold is materialised exactly as phase 1 read it; a larger file is not retained and is
 * streamed through {@link XmlTable#streamRows(URI, String, java.util.function.Consumer)} instead.
 */
class XmlTableTest {

  private static final String ROWS = "/countries/country";

  /** Generates an XML document with {@code count} records under {@code /countries/country}. */
  private static String generateCountries(int count) {
    StringBuilder xml = new StringBuilder("<countries>");
    for (int i = 0; i < count; i++) {
      xml.append("<country><code>C")
          .append(i)
          .append("</code><name>Country ")
          .append(i)
          .append("</name></country>");
    }
    return xml.append("</countries>").toString();
  }

  @Test
  void aSmallClasspathFileIsMaterialisedWithTheDefaultThreshold() {
    XmlTable table = XmlTable.load(URI.create("classpath:/countries.xml"), ROWS);

    assertThat(table.materialised()).isTrue();
    assertThat(table.rows()).hasSize(4);
  }

  @Test
  void aFileAboveTheDefaultThresholdIsNotMaterialised(@TempDir Path dir) throws Exception {
    // Pins the documented default of 50_000 record elements: one record more is streamed.
    Path xml = dir.resolve("above-default.xml");
    Files.writeString(xml, generateCountries(XmlTable.DEFAULT_MAX_IN_MEMORY_ROWS + 1));

    XmlTable table = XmlTable.load(xml.toUri(), ROWS);

    assertThat(table.materialised()).isFalse();
    assertThatThrownBy(table::rows).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aFileAtTheExplicitThresholdIsMaterialised(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("at-threshold.xml");
    Files.writeString(xml, generateCountries(3));

    XmlTable table = XmlTable.load(xml.toUri(), ROWS, 3);

    assertThat(table.materialised()).isTrue();
    assertThat(table.rows()).hasSize(3);
  }

  @Test
  void aFileAboveTheExplicitThresholdIsNotMaterialised(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("above-threshold.xml");
    Files.writeString(xml, generateCountries(4));

    XmlTable table = XmlTable.load(xml.toUri(), ROWS, 3);

    assertThat(table.materialised()).isFalse();
    assertThatThrownBy(table::rows).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aZeroThresholdAlwaysStreams(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("zero.xml");
    Files.writeString(xml, generateCountries(1));

    XmlTable table = XmlTable.load(xml.toUri(), ROWS, 0);

    assertThat(table.materialised()).isFalse();
  }

  @Test
  void aNegativeThresholdFailsFast(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("negative.xml");
    Files.writeString(xml, generateCountries(1));

    assertThatThrownBy(() -> XmlTable.load(xml.toUri(), ROWS, -1))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aNonSimpleRowsXPathKeepsTheInMemoryRead(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("predicate.xml");
    Files.writeString(xml, generateCountries(3));

    // A rows XPath with a predicate is not streamable: the in-memory read applies at any size.
    XmlTable table = XmlTable.load(xml.toUri(), "/countries/country[code]", 0);

    assertThat(table.materialised()).isTrue();
    assertThat(table.rows()).hasSize(3);
  }

  @Test
  void aRowsXPathThatSelectsNothingFailsFastInTheStreamingPass(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("no-rows.xml");
    Files.writeString(xml, generateCountries(3));

    assertThatThrownBy(() -> XmlTable.load(xml.toUri(), "/countries/nonexistent", 0))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void anUnparseableFileFailsTheStreamingPass(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("broken.xml");
    Files.writeString(xml, "<countries><country><code>C0</code>");

    assertThatThrownBy(() -> XmlTable.load(xml.toUri(), ROWS, 0))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void aDoctypeIsRefusedInTheStreamingPass(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("doctype.xml");
    Files.writeString(
        xml,
        "<?xml version=\"1.0\"?>"
            + "<!DOCTYPE countries [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>"
            + "<countries><country><code>C0</code><name>&xxe;</name></country></countries>");

    assertThatThrownBy(() -> XmlTable.load(xml.toUri(), ROWS, 0))
        .isInstanceOf(SourceException.class);
    assertThatThrownBy(() -> XmlTable.streamRows(xml.toUri(), ROWS, row -> {}))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamRowsHandsEveryRecordInDocumentOrder(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("stream.xml");
    Files.writeString(xml, generateCountries(3));
    List<Element> records = new ArrayList<>();

    XmlTable.streamRows(xml.toUri(), ROWS, records::add);

    assertThat(records).hasSize(3);
    assertThat(records.get(0).getTagName()).isEqualTo("country");
    assertThat(records.get(0).getElementsByTagName("code").item(0).getTextContent())
        .isEqualTo("C0");
    assertThat(records.get(2).getElementsByTagName("name").item(0).getTextContent())
        .isEqualTo("Country 2");
  }

  @Test
  void streamRowsRefusesANonSimpleRowsXPath(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("stream-predicate.xml");
    Files.writeString(xml, generateCountries(1));

    assertThatThrownBy(
            () -> XmlTable.streamRows(xml.toUri(), "/countries/country[code]", row -> {}))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamRowsCarriesTheInScopeXmlLangOntoEachRecord(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("stream-lang.xml");
    Files.writeString(
        xml,
        "<countries xml:lang=\"nl\">"
            + "<country><code>BE</code></country>"
            + "<country xml:lang=\"fr\"><code>FR</code></country>"
            + "</countries>");
    List<Element> records = new ArrayList<>();

    XmlTable.streamRows(xml.toUri(), ROWS, records::add);

    assertThat(records).hasSize(2);
    // The root's xml:lang is inherited by the record that declares none; a record's own wins.
    assertThat(records.get(0).getAttribute("xml:lang")).isEqualTo("nl");
    assertThat(records.get(1).getAttribute("xml:lang")).isEqualTo("fr");
  }

  @Test
  void streamRowsReadsNestedContentAndAttributes(@TempDir Path dir) throws Exception {
    Path xml = dir.resolve("stream-nested.xml");
    Files.writeString(
        xml,
        "<countries><country code=\"BE\">"
            + "<capital><name>Brussel</name></capital>"
            + "</country></countries>");
    List<Element> records = new ArrayList<>();

    XmlTable.streamRows(xml.toUri(), ROWS, records::add);

    assertThat(records).hasSize(1);
    Element record = records.get(0);
    assertThat(record.getAttribute("code")).isEqualTo("BE");
    assertThat(record.getElementsByTagName("name").item(0).getTextContent()).isEqualTo("Brussel");
  }
}
