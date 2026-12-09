/**
 * The {@code text} communication protocol: reads a UTCP manual or an OpenAPI document passed directly as a string in
 * the call template's {@code content}.
 *
 * <p>
 * The protocol never touches the file system; files are read by the {@code file} protocol of utcp-file. Register it
 * with {@link io.nncdevel.utcp.text.TextPlugin}, which {@link java.util.ServiceLoader} finds on the class path.
 */
@NullMarked
package io.nncdevel.utcp.text;

import org.jspecify.annotations.NullMarked;
