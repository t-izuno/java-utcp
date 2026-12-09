package io.nncdevel.utcp.http;

import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.security.OAuth2TokenClient;
import io.nncdevel.utcp.security.SecureHttpClient;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * Builds the requests of the {@code http}, {@code sse}, and {@code streamable_http} protocols and sends them through
 * the client that enforces the trust boundary. Every request of the module goes through {@link #send}, so the
 * request-side rules and the handling of rejected OAuth2 tokens are applied in one place. Instances are safe for
 * concurrent use.
 */
final class RequestSender {

    private final SecureHttpClient client;

    private final RequestFactory requests;

    /**
     * Creates a sender from a registry.
     *
     * @param registry provides the JSON codec and the HTTP client factory
     */
    RequestSender(UtcpRegistry registry) {
        JsonCodec codec = registry.jsonCodec();
        this.client = SecureHttpClient.create(registry.httpClientFactory());
        this.requests = new RequestFactory(codec, new OAuth2TokenClient(client, codec));
    }

    /**
     * Builds a request and sends it. The caller owns the returned body stream and must close it.
     *
     * @param spec the request fields of the call template
     * @param args the tool arguments
     * @param timeout how long to wait for the response headers
     * @param context what the request is for; used in error messages
     * @return the response, whatever its status
     * @throws io.nncdevel.utcp.exception.UtcpSecurityException if the request would cross the trust boundary
     * @throws UtcpException if the request cannot be built
     * @throws IOException if sending or receiving fails
     * @throws InterruptedException if the thread is interrupted
     */
    HttpResponse<InputStream> send(RequestSpec spec, Map<String, ?> args, Duration timeout, String context)
            throws IOException, InterruptedException {
        RequestFactory.PreparedRequest prepared = requests.prepare(spec, args, timeout, context);
        return client.send(prepared.request(), HttpResponse.BodyHandlers.ofInputStream(), prepared.credentials(),
                context);
    }

    /**
     * Creates the exception for a response that is not a success, after reading the start of its body and closing it. A
     * 401 response drops the cached OAuth2 token of the request, so the next call fetches a new one.
     *
     * @param spec the request fields the response answers
     * @param subject what failed, such as {@code Call of tool 'x'}
     * @param response the response
     * @return the exception
     * @throws IOException if reading the body fails
     */
    UtcpException statusError(RequestSpec spec, String subject, HttpResponse<InputStream> response)
            throws IOException {
        String body = HttpResponses.readErrorBody(response.body());
        requests.tokenRejected(spec.auth(), response.statusCode());
        return HttpResponses.statusError(subject, response, body);
    }
}
