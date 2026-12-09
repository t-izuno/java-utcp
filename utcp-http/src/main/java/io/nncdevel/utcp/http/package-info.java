/**
 * The {@code http}, {@code sse}, and {@code streamable_http} communication protocols.
 *
 * <p>
 * {@link io.nncdevel.utcp.http.HttpPlugin} registers the three call template types and their protocols. Every request
 * goes through the client-enforced trust boundary of the core ({@code io.nncdevel.utcp.security}): HTTPS or loopback
 * HTTP only, redirects validated hop by hop, no credentials across origins, no loopback URLs declared by remotely
 * discovered manuals, and no CR or LF in header names or values.
 */
@NullMarked
package io.nncdevel.utcp.http;

import org.jspecify.annotations.NullMarked;
