package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;

/**
 * The SPARQL editor island of feature 096, phase 1 (ADR 0124, spec 096): a self-built,
 * progressively enhanced editor on a pinned, self-hosted CodeMirror 6 bundle. This class holds the
 * pin and the serving contract of the island's vendored files — one place to change when the pin is
 * updated deliberately, like any other dependency.
 *
 * <p>The island files are vendored on the classpath under {@code editor-island/<version>/} and
 * served from SPieGeL's own host through the existing {@code static} endpoint machinery ({@link
 * StaticEndpointHandler}: classpath-first resolution, content type by extension, long-lived
 * immutable caching, 404 for a missing file and for a path that tries to escape the directory). No
 * CDN is involved (ADR 0124, decision 6; ADR 0025, decision 6). The licence notice of the bundled
 * library travels next to the script as {@code NOTICE.txt}.
 *
 * <p>The route is registered per tenant in {@link EndpointRouteRegistrar}, next to the sitemap,
 * robots.txt and {@code /editor} routes that likewise live outside the endpoint kinds, so every
 * tenant serves the island without any new configuration (spec 096 AC-8.1). The script URL a page
 * references is absolute — {@code tenant.base()} plus the pinned path, the same form the hydra
 * context URL of {@code DocumentEndpointHandler} takes — so a tenant matched by path prefix keeps
 * working: {@code TenantFilter} strips the prefix before route matching while the tenant's base
 * carries it.
 */
public final class EditorIsland {

  private EditorIsland() {}

  /** The pin of the island bundle. Updating it is a deliberate change, like any dependency. */
  public static final String VERSION = "1.0.1";

  /** The path template of the fixed route that serves the vendored island files. */
  public static final String PATH_TEMPLATE = "/editor-island/{*file}";

  /**
   * The classpath directory the vendored island files are served from, in the bare-directory form
   * {@link StaticEndpointHandler} resolves (it prepends {@code classpath:} itself).
   */
  public static final String LOCATION = "editor-island/";

  /** The file name of the island script inside the versioned directory. */
  public static final String SCRIPT_FILE = "sparql-editor-island.js";

  /** The file name of the licence notice inside the versioned directory. */
  public static final String NOTICE_FILE = "NOTICE.txt";

  /** The path of the pinned island script, without the tenant's base. */
  public static final String SCRIPT_PATH = "/editor-island/" + VERSION + "/" + SCRIPT_FILE;

  /**
   * The absolute URL of the pinned island script on the tenant's own host — the form a page
   * references in its {@code <script src>}. Same-origin, so the strict CSP's {@code 'self'} allows
   * it.
   */
  public static String scriptUrl(TenantConfiguration tenant) {
    return tenant.base() + SCRIPT_PATH;
  }

  /** The fixed endpoint configuration of the island's static route. */
  public static EndpointConfiguration endpointConfiguration() {
    return new EndpointConfiguration(
        EndpointConfiguration.Kind.STATIC, PATH_TEMPLATE, LOCATION, 0, null);
  }
}
