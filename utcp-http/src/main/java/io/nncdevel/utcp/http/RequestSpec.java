package io.nncdevel.utcp.http;

import io.nncdevel.utcp.data.auth.Auth;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The fields of a call template that decide how tool arguments become an HTTP request. The three call templates of this
 * module share the same routing rules, so they are reduced to this record before a request is built.
 *
 * @param method the HTTP method
 * @param urlTemplate the URL with {@code {name}} path placeholders
 * @param headers static headers, or {@code null}
 * @param bodyField the argument sent as the body, or {@code null}
 * @param headerFields the arguments sent as headers, or {@code null}
 * @param contentType the {@code Content-Type} of a body unless a header sets it
 * @param auth the authentication, or {@code null}
 */
record RequestSpec(String method, String urlTemplate, @Nullable Map<String, String> headers,
        @Nullable String bodyField, @Nullable List<String> headerFields, String contentType, @Nullable Auth auth) {

    /**
     * Returns a copy without a body field and header fields, for manual discovery, which sends no tool arguments.
     *
     * @param discoveryMethod the method of the discovery request
     * @return the copy
     */
    RequestSpec forDiscovery(String discoveryMethod) {
        return new RequestSpec(discoveryMethod, urlTemplate, headers, null, null, contentType, auth);
    }
}
