/**
 * The client-enforced trust boundary shared by every HTTP-based protocol.
 *
 * <p>
 * The UTCP specification ({@code docs/security.md}, "Client-Enforced Trust Boundary") requires clients to enforce these
 * rules regardless of configuration:
 *
 * <ul>
 * <li>every destination uses HTTPS/WSS, or plain HTTP/WS to a literal loopback address ({@link TrustBoundary});
 * <li>redirects are re-validated hop by hop and credentials are not forwarded across origins ({@link RedirectRules},
 * which {@link SecureHttpClient} applies);
 * <li>a manual or OpenAPI specification discovered from a non-loopback origin may not declare loopback URLs
 * ({@link TrustBoundary#requireNoLoopbackDeclarations});
 * <li>header names and values never carry CR or LF ({@link HeaderValidator});
 * <li>OAuth2 tokens are fetched without following redirects and cached per full credential configuration
 * ({@link OAuth2TokenClient}).
 * </ul>
 *
 * <p>
 * Every protocol that connects over HTTP or WebSocket (HTTP, SSE, streamable HTTP, MCP, WebSocket) uses these rules, so
 * they live in the core rather than in one protocol module. Violations raise
 * {@link io.nncdevel.utcp.exception.UtcpSecurityException}.
 */
@NullMarked
package io.nncdevel.utcp.security;

import org.jspecify.annotations.NullMarked;
