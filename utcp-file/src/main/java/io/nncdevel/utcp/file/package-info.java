/**
 * The {@code file} communication protocol: reads a UTCP manual or an OpenAPI document from a JSON or YAML file inside
 * the client's root directory.
 *
 * <p>
 * Every path is confined to {@link io.nncdevel.utcp.client.UtcpClient#rootDir()}: relative paths are resolved against
 * it, symbolic links are resolved before the check, and a file whose real path lies outside the root is refused.
 * Register the protocol with {@link io.nncdevel.utcp.file.FilePlugin}, which {@link java.util.ServiceLoader} finds on
 * the class path.
 */
@NullMarked
package io.nncdevel.utcp.file;

import org.jspecify.annotations.NullMarked;
