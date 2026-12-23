package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * One {@code static} endpoint: serves files from a configured directory, such as the tenant's
 * JSON-LD contexts (ADR 0017, decision 4; ADR 0031, decision 2). The endpoint's {@code location} is
 * the directory, for example {@code contexts/}; it is resolved against the classpath first ({@code
 * classpath:contexts/…}), and otherwise as a directory on the file system, relative to the working
 * directory. The path template may end in a multi-segment variable, such as {@code
 * /context/{*file}}, whose value is the file's path inside the directory; the format suffix is not
 * taken off the path for a {@code static} endpoint, so a file such as {@code /context/v1.jsonld}
 * keeps its name (ADR 0031, decision 9).
 *
 * <p>The {@code Content-Type} follows the file's extension ({@code .jsonld} is served as {@code
 * application/ld+json}). The files are versioned and immutable (ADR 0017, decisions 3 and 4), so
 * every response carries a long-lived {@code Cache-Control: public, max-age=31536000, immutable}. A
 * file that does not exist is answered with a {@code 404} problem response, and a path that tries
 * to escape the directory is refused the same way.
 */
public class StaticEndpointHandler {

  /**
   * Contexts are versioned and immutable (ADR 0017, decisions 3 and 4): cache for a year and never
   * revalidate.
   */
  private static final String CACHE_CONTROL = "public, max-age=31536000, immutable";

  /** The media types of the file extensions SPieGeL serves, by extension without the dot. */
  private static final Map<String, MediaType> CONTENT_TYPES =
      Map.ofEntries(
          Map.entry("jsonld", MediaType.parseMediaType("application/ld+json")),
          Map.entry("json", MediaType.APPLICATION_JSON),
          Map.entry("ttl", MediaType.parseMediaType("text/turtle")),
          Map.entry("nt", MediaType.parseMediaType("application/n-triples")),
          Map.entry("rdf", MediaType.parseMediaType("application/rdf+xml")),
          Map.entry("html", MediaType.TEXT_HTML),
          Map.entry("css", MediaType.parseMediaType("text/css")),
          Map.entry("js", MediaType.parseMediaType("text/javascript")),
          Map.entry("svg", MediaType.parseMediaType("image/svg+xml")),
          Map.entry("png", MediaType.IMAGE_PNG),
          Map.entry("txt", MediaType.TEXT_PLAIN));

  private final TenantConfiguration tenant;
  private final EndpointConfiguration endpoint;
  private final ResourceLoader resourceLoader = new DefaultResourceLoader();

  public StaticEndpointHandler(TenantConfiguration tenant, EndpointConfiguration endpoint) {
    this.tenant = tenant;
    this.endpoint = endpoint;
  }

  /**
   * Handles a request that matched this endpoint's path template.
   *
   * @param pathVariables the variables of the endpoint's path template, such as {@code file} of
   *     {@code {*file}}
   * @param request the incoming request, with the path as sent
   * @return the file's bytes with their content type and the long-lived cache header, or a {@code
   *     404} problem response when there is no such file
   */
  public ResponseEntity<?> serve(
      @PathVariable Map<String, String> pathVariables, HttpServletRequest request) {
    // A multi-segment variable such as {*file} captures the rest of the path with its leading
    // slash, so that is taken off before the file is resolved inside the location directory.
    String file = pathVariables.getOrDefault("file", "");
    if (file.startsWith("/")) {
      file = file.substring(1);
    }
    if (escapesDirectory(file)) {
      return NotFoundFallbackHandler.notFoundResponse(request);
    }
    Resource resource = resolve(file);
    if (resource == null || !resource.exists() || !resource.isReadable()) {
      return NotFoundFallbackHandler.notFoundResponse(request);
    }
    try {
      byte[] body = resource.getContentAsByteArray();
      ResponseEntity.BodyBuilder response =
          ResponseEntity.ok()
              .contentType(contentTypeOf(file))
              .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
              .header(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*");
      // AC-3.10, FR-CN-09 (feature 047): HEAD answers with the same status and headers as GET —
      // among them the Content-Length of the GET body — and an empty body.
      return HeadContentLength.respond(response, request, body);
    } catch (IOException exception) {
      return NotFoundFallbackHandler.notFoundResponse(request);
    }
  }

  /**
   * Resolves a file inside the endpoint's location: against the classpath first, then on the file
   * system relative to the working directory.
   */
  private Resource resolve(String file) {
    String location = endpoint.location();
    if (location == null || location.isBlank()) {
      return null;
    }
    String directory = location.endsWith("/") ? location : location + "/";
    Resource onClasspath = resourceLoader.getResource("classpath:" + directory + file);
    if (onClasspath.exists()) {
      return onClasspath;
    }
    return new FileSystemResource(Paths.get(directory, file));
  }

  /**
   * Whether a path tries to escape the endpoint's directory: absolute, or with a {@code ..}
   * segment.
   */
  private static boolean escapesDirectory(String file) {
    if (file.isEmpty()) {
      return false;
    }
    Path path = Paths.get(file);
    if (path.isAbsolute()) {
      return true;
    }
    for (String segment : file.split("/")) {
      if (segment.equals("..")) {
        return true;
      }
    }
    return false;
  }

  /**
   * The content type of a file, by its extension, falling back to {@code application/octet-stream}.
   */
  private static MediaType contentTypeOf(String file) {
    int dot = file.lastIndexOf('.');
    if (dot >= 0 && dot < file.length() - 1) {
      MediaType known =
          CONTENT_TYPES.get(file.substring(dot + 1).toLowerCase(java.util.Locale.ROOT));
      if (known != null) {
        return known;
      }
      return MediaTypeFactory.getMediaType(file).orElse(MediaType.APPLICATION_OCTET_STREAM);
    }
    return MediaTypeFactory.getMediaType(file).orElse(MediaType.APPLICATION_OCTET_STREAM);
  }
}
