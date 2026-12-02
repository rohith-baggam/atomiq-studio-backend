package com.shared.security;

import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * Per-launch shared secret between the desktop shell and this backend.
 *
 * <p>The Tauri shell generates a random secret at every launch, passes it to the sidecar as {@code
 * ATOMIQ_API_SECRET} and gives it to its own webview, which sends it as {@code X-AtomIQ-Key} on
 * every request. Requests without it are rejected before any endpoint runs, so other programs on
 * the same machine can't use the loopback API (list/edit/delete profiles, run queries). When no
 * secret is configured (developer {@code quarkus dev}) the check is off.
 */
@Provider
@Priority(Priorities.AUTHENTICATION - 100)
public class ApiSecretFilter implements ContainerRequestFilter {

  public static final String HEADER = "X-AtomIQ-Key";

  /*
   * Read from config at RUN time, not injected: JAX-RS providers are created during the native
   * image's static-init phase, so an injected value would be frozen at build time (null) and
   * Quarkus then refuses to start when the shell passes the real per-launch secret.
   */
  private volatile String expected;
  private volatile boolean loaded;

  private String expectedSecret() {
    if (!loaded) {
      expected =
          ConfigProvider.getConfig()
              .getOptionalValue("atomiq.api.secret", String.class)
              .map(String::trim)
              .filter(s -> !s.isEmpty())
              .orElse(null);
      loaded = true;
    }
    return expected;
  }

  @Override
  public void filter(ContainerRequestContext ctx) {
    String expected = expectedSecret();
    if (expected == null) return; // dev mode: no shell, no secret
    if ("api/health".equals(ctx.getUriInfo().getPath().replaceAll("^/+|/+$", ""))) return;
    String given = ctx.getHeaderString(HEADER);
    if (given == null
        || !MessageDigest.isEqual(
            expected.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8))) {
      ctx.abortWith(
          Response.status(Response.Status.FORBIDDEN)
              .type(MediaType.APPLICATION_JSON)
              .entity(Map.of("message", "Forbidden: missing or wrong app key", "results", ""))
              .build());
    }
  }
}
