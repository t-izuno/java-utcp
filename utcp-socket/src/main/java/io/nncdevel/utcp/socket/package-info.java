/**
 * The {@code tcp} and {@code udp} communication protocols.
 *
 * <p>
 * The protocols are listed in the API reference of the UTCP specification
 * ({@code docs/api/plugins/communication_protocols/socket}), which documents only that neither protocol streams
 * natively, so a streaming call yields the whole result as one value. The call template fields ({@code host},
 * {@code port}, {@code request_data_format}, {@code request_data_template}, {@code response_byte_format}, the TCP
 * framing fields, and {@code number_of_response_datagrams}) use the JSON names that other UTCP implementations read and
 * write, so manuals can be shared.
 *
 * <p>
 * Both protocols discover a manual by sending <code>{"type": "utcp"}</code> and reading a UTCP manual as the answer.
 */
@NullMarked
package io.nncdevel.utcp.socket;

import org.jspecify.annotations.NullMarked;
