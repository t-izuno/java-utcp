package io.nncdevel.utcp.http;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.openapi.OpenApiConverter;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.security.SecureHttpClient;
import io.nncdevel.utcp.security.TrustBoundary;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Fetches a manual over HTTP: a UTCP manual, or for the {@code http} protocol an OpenAPI document converted with
 * {@link OpenApiConverter}.
 *
 * <p>
 * The trust boundary applies to the whole exchange: the request goes through {@link SecureHttpClient}, and the manual
 * is refused when it was discovered from a non-loopback origin but declares a loopback URL ({@code docs/security.md},
 * "No redirection at loopback"). The decision uses the final URL after redirects, and covers the endpoints of every
 * tool call template as reported by {@link TrustBoundary#declaredEndpoints}: tool URLs, converted OpenAPI server URLs,
 * OAuth2 {@code token_url}s, and the destinations of other call template types. A document longer than 16 MiB fails the
 * discovery.
 */
final class ManualDiscovery {

    /** The discovery timeout of the HTTP protocol page ("10 seconds for tool discovery"). */
    static final Duration TIMEOUT = Duration.ofSeconds(10);

    private static final String CONTEXT = "manual discovery";

    private final HttpProtocolSupport support;

    private final UtcpRegistry registry;

    /**
     * Creates a discovery helper.
     *
     * @param support sends the discovery request and parses the fetched document
     * @param registry converts the manual and the call templates of converted OpenAPI operations
     */
    ManualDiscovery(HttpProtocolSupport support, UtcpRegistry registry) {
        this.support = support;
        this.registry = registry;
    }

    /**
     * Fetches and checks a manual. Failures are returned as a failed result, as the protocol interface requires.
     *
     * @param template the manual call template
     * @param spec the discovery request
     * @param openApi whether an OpenAPI document is converted; when {@code false}, only UTCP manuals are accepted
     * @param authTools the authentication for converted tools, or {@code null}
     * @return the result
     */
    RegisterManualResult discover(CallTemplate template, RequestSpec spec, boolean openApi, @Nullable Auth authTools) {
        try {
            return RegisterManualResult.success(template, fetch(template, spec, openApi, authTools));
        } catch (UtcpException | IOException e) {
            return RegisterManualResult.failure(template, List.of("Manual discovery for '" + template.name()
                    + "' failed: " + e.getMessage()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return RegisterManualResult.failure(template, List.of("Manual discovery for '" + template.name()
                    + "' was interrupted"));
        }
    }

    private UtcpManual fetch(CallTemplate template, RequestSpec spec, boolean openApi, @Nullable Auth authTools)
            throws IOException, InterruptedException {
        HttpResponse<InputStream> response = support.send(spec, Map.of(), TIMEOUT, CONTEXT);
        if (!HttpResponses.isSuccess(response.statusCode())) {
            throw support.statusError(spec, CONTEXT, response);
        }
        URI finalUrl = response.uri();
        Map<String, Object> document = parseDocument(HttpResponses.readBody(response.body()), isYaml(response,
                finalUrl));
        UtcpManual manual;
        if (openApi && OpenApiConverter.isOpenApiDocument(document)) {
            manual = OpenApiConverter.builder(document, registry).specUrl(finalUrl.toString()).callTemplateName(template
                    .name()).authTools(authTools).build().convert();
        } else {
            manual = registry.manualFromMap(document);
        }
        TrustBoundary.requireNoLoopbackDeclarations(finalUrl, declaredUrls(manual), "manual '" + template.name()
                + "'");
        return manual;
    }

    private Map<String, Object> parseDocument(String body, boolean yaml) {
        if (yaml) {
            return support.codec().parseYamlObject(body);
        }
        return support.codec().parseJsonObject(body);
    }

    private static boolean isYaml(HttpResponse<?> response, URI finalUrl) {
        if (HttpResponses.mediaType(response).contains("yaml")) {
            return true;
        }
        String path = Objects.requireNonNullElse(finalUrl.getPath(), "").toLowerCase(Locale.ROOT);
        return path.endsWith(".yaml") || path.endsWith(".yml");
    }

    private List<String> declaredUrls(UtcpManual manual) {
        List<String> urls = new ArrayList<>();
        for (Tool tool : manual.tools()) {
            urls.addAll(TrustBoundary.declaredEndpoints(registry.callTemplateToMap(tool.toolCallTemplate())));
        }
        return urls;
    }
}
