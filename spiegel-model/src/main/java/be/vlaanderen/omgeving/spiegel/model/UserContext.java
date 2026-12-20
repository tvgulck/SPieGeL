package be.vlaanderen.omgeving.spiegel.model;

import java.util.Objects;
import java.util.Set;

/**
 * Represents the identity and authorization context of the user performing a request.
 *
 * <p>A {@code UserContext} carries the {@linkplain #username() username} and the {@linkplain
 * #roles() roles} assigned to that user. Outbound port adapters (e.g. repositories querying a
 * SPARQL endpoint or Virtuoso) use this information to determine and enforce the appropriate access
 * rights when resolving or filtering a {@link SpResource}.
 *
 * @param username the identifier of the authenticated user; never {@code null}
 * @param roles the set of roles granted to the user, used to determine access rights; never {@code
 *     null}, but may be empty
 * @param accessLevel the caller's effective access level (FR-AC-02), computed by the inbound
 *     adapter from the tenant's role-to-level mapping and carried along so outbound adapters can
 *     pick per-level credentials (FR-AC-03); {@code "public"} when unknown
 */
public record UserContext(String username, Set<String> roles, String accessLevel) {
  public UserContext {
    if (username == null) {
      throw new IllegalArgumentException("Username cannot be null");
    }
    if (roles == null) {
      throw new IllegalArgumentException("Roles cannot be null");
    }
    if (accessLevel == null || accessLevel.isBlank()) {
      accessLevel = "public";
    }
  }

  public UserContext(String username, Set<String> roles) {
    this(username, roles, "public");
  }

  public static UserContext of(String username, Set<String> roles) {
    return new UserContext(username, roles);
  }

  public static UserContext of(String username, Set<String> roles, String accessLevel) {
    return new UserContext(username, roles, accessLevel);
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    UserContext that = (UserContext) o;
    return Objects.equals(username, that.username) && Objects.equals(roles, that.roles);
  }

  @Override
  public int hashCode() {
    return Objects.hash(username, roles);
  }
}
