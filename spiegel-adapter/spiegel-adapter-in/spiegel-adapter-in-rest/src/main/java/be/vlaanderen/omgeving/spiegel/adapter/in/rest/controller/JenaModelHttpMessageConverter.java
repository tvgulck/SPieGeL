package be.vlaanderen.omgeving.spiegel.adapter.in.rest.controller;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.RdfFormat;
import java.io.IOException;
import java.util.Arrays;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpOutputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.AbstractHttpMessageConverter;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.HttpMessageNotWritableException;

/**
 * Writes a Jena {@link Model} in any of the five RDF formats SPieGeL offers (FR-3, FR-CN-01): the
 * {@link Lang} is taken from the response's {@code Content-Type}, which the document handler sets
 * explicitly after content negotiation, so no parameters of an {@code Accept} header reach the
 * response (AC-3.16). Without a content type, Turtle is written.
 */
public class JenaModelHttpMessageConverter extends AbstractHttpMessageConverter<Model> {

  public JenaModelHttpMessageConverter() {
    super(Arrays.stream(RdfFormat.values()).map(RdfFormat::mediaType).toArray(MediaType[]::new));
  }

  @Override
  protected boolean supports(Class<?> clazz) {
    return Model.class.isAssignableFrom(clazz);
  }

  @Override
  protected Model readInternal(Class<? extends Model> clazz, HttpInputMessage inputMessage)
      throws IOException, HttpMessageNotReadableException {
    return null;
  }

  @Override
  protected void writeInternal(Model model, HttpOutputMessage outputMessage)
      throws IOException, HttpMessageNotWritableException {
    MediaType contentType = outputMessage.getHeaders().getContentType();

    Lang lang = getLang(contentType);

    RDFDataMgr.write(outputMessage.getBody(), model, lang);
  }

  private Lang getLang(MediaType mediaType) {
    if (mediaType == null) {
      return Lang.TURTLE;
    }
    return Arrays.stream(RdfFormat.values())
        .filter(format -> mediaType.isCompatibleWith(format.mediaType()))
        .findFirst()
        .map(RdfFormat::lang)
        .orElseThrow(
            () -> new HttpMessageNotWritableException("Unsupported RDF media type: " + mediaType));
  }
}
