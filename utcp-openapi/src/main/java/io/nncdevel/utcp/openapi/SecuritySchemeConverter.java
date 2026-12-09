package io.nncdevel.utcp.openapi;

import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.data.auth.BasicAuth;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Converts the security requirements of an operation into UTCP authentication.
 *
 * <p>
 * Supported schemes: {@code apiKey} (header, query, cookie) becomes {@code api_key}; HTTP basic becomes {@code basic};
 * HTTP bearer becomes {@code api_key} in the {@code Authorization} header with the value {@code Bearer ${...}}; OAuth2
 * with the client credentials flow ({@code clientCredentials} in 3.x, {@code application} in 2.0) becomes
 * {@code oauth2}. Other schemes and flows need user interaction or are not expressible in UTCP and produce no
 * authentication.
 *
 * <p>
 * Credentials are never taken from the document: they are variable references such as {@code ${API_KEY}}, which the
 * client resolves from the manual's variables. Names are fixed per kind of credential ({@code API_KEY},
 * {@code USERNAME} and {@code PASSWORD}, {@code CLIENT_ID} and {@code CLIENT_SECRET}) so that every operation of a
 * document uses the same variables. When a document defines several schemes of the same kind, each name gets the scheme
 * name as a suffix ({@code API_KEY_READ_KEY}) so that the credentials of different schemes do not collide.
 */
final class SecuritySchemeConverter {

    private enum Kind {
        API_KEY, BASIC, OAUTH2
    }

    private final Map<?, ?> schemes;
    private final List<?> defaultRequirements;
    private final @Nullable Auth authTools;
    private final Map<Kind, Integer> schemeCountByKind = new EnumMap<>(Kind.class);

    /**
     * Creates the mapper.
     *
     * @param schemes the resolved security schemes by name ({@code components.securitySchemes} or
     *     {@code securityDefinitions})
     * @param defaultRequirements the document-level {@code security} requirements
     * @param authTools authentication supplied by the user for operations that require authentication, or {@code null}
     */
    SecuritySchemeConverter(Map<?, ?> schemes, List<?> defaultRequirements, @Nullable Auth authTools) {
        this.schemes = schemes;
        this.defaultRequirements = defaultRequirements;
        this.authTools = authTools;
        for (Object scheme : schemes.values()) {
            Kind kind = kind(NodeUtils.object(scheme));
            if (kind != null) {
                schemeCountByKind.merge(kind, 1, Integer::sum);
            }
        }
    }

    /**
     * Returns the authentication of an operation.
     *
     * <p>
     * The operation's {@code security} replaces the document-level one; an empty array removes it. Requirements are
     * alternatives, and the first one that consists of a single supported scheme is used, because a UTCP call template
     * carries one authentication. When {@code authTools} is set and has the same type and placement as that scheme, it
     * is used instead of the generated variable references.
     *
     * @param operation the resolved operation object
     * @param baseUrl the operation's base URL, against which a relative OAuth2 token URL is resolved
     * @return the authentication, or {@code null} when the operation needs none or none can be expressed
     */
    @Nullable
    Auth authFor(Map<?, ?> operation, String baseUrl) {
        List<?> requirements = operation.containsKey("security")
                ? NodeUtils.list(operation.get("security"))
                : defaultRequirements;
        for (Object requirement : requirements) {
            Map<?, ?> schemesOfRequirement = NodeUtils.object(requirement);
            if (schemesOfRequirement.size() != 1) {
                continue;
            }
            Map.Entry<?, ?> entry = schemesOfRequirement.entrySet().iterator().next();
            String name = String.valueOf(entry.getKey());
            Auth auth = toAuth(name, NodeUtils.object(schemes.get(name)), NodeUtils.strings(entry.getValue()), baseUrl);
            if (auth != null) {
                return authTools != null && compatible(auth, authTools) ? authTools : auth;
            }
        }
        return null;
    }

    private @Nullable Auth toAuth(String name, Map<?, ?> scheme, List<String> requiredScopes, String baseUrl) {
        Kind kind = kind(scheme);
        if (kind == null) {
            return null;
        }
        String suffix = schemeCountByKind.getOrDefault(kind, 0) > 1 ? "_" + variableSuffix(name) : "";
        return switch (kind) {
            case API_KEY -> apiKey(scheme, suffix);
            case BASIC -> new BasicAuth(variable("USERNAME", suffix), variable("PASSWORD", suffix));
            case OAUTH2 -> oauth2(scheme, requiredScopes, suffix, baseUrl);
        };
    }

    private static ApiKeyAuth apiKey(Map<?, ?> scheme, String suffix) {
        if (isHttpScheme(scheme, "bearer")) {
            return new ApiKeyAuth("Bearer " + variable("API_KEY", suffix), "Authorization",
                    ApiKeyAuth.Location.HEADER);
        }
        String in = NodeUtils.string(scheme.get("in"));
        String name = NodeUtils.nonEmptyString(scheme.get("name"));
        return new ApiKeyAuth(variable("API_KEY", suffix), name == null ? ApiKeyAuth.DEFAULT_VAR_NAME : name,
                ApiKeyAuth.Location.valueOf(in == null ? "HEADER" : in.toUpperCase(Locale.ROOT)));
    }

    private static OAuth2Auth oauth2(Map<?, ?> scheme, List<String> requiredScopes, String suffix, String baseUrl) {
        Map<?, ?> flow = clientCredentialsFlow(scheme);
        String tokenUrl = String.valueOf(flow.get("tokenUrl"));
        // The operation's required scopes are requested rather than every scope the flow defines (least privilege).
        String scope = requiredScopes.isEmpty() ? null : String.join(" ", requiredScopes);
        return new OAuth2Auth(ServerUrlConverter.resolveAgainst(baseUrl, tokenUrl), variable("CLIENT_ID", suffix),
                variable("CLIENT_SECRET", suffix), scope);
    }

    private static @Nullable Kind kind(Map<?, ?> scheme) {
        String type = NodeUtils.string(scheme.get("type"));
        if (type == null) {
            return null;
        }
        // The type values are case-sensitive in both OpenAPI 2.0 and 3.x.
        return switch (type) {
            case "apiKey" -> isSupportedLocation(scheme.get("in")) ? Kind.API_KEY : null;
            case "basic" -> Kind.BASIC;
            case "http" -> isHttpScheme(scheme, "basic")
                    ? Kind.BASIC
                    : isHttpScheme(scheme, "bearer") ? Kind.API_KEY : null;
            case "oauth2" -> NodeUtils.nonEmptyString(clientCredentialsFlow(scheme).get("tokenUrl")) != null
                    ? Kind.OAUTH2
                    : null;
            default -> null;
        };
    }

    private static boolean isSupportedLocation(@Nullable Object in) {
        return in == null || "header".equals(in) || "query".equals(in) || "cookie".equals(in);
    }

    private static boolean isHttpScheme(Map<?, ?> scheme, String httpScheme) {
        String value = NodeUtils.string(scheme.get("scheme"));
        return "http".equals(scheme.get("type")) && httpScheme.equalsIgnoreCase(value);
    }

    private static Map<?, ?> clientCredentialsFlow(Map<?, ?> scheme) {
        if (scheme.containsKey("flows")) {
            return NodeUtils.object(NodeUtils.object(scheme.get("flows")).get("clientCredentials"));
        }
        return "application".equals(scheme.get("flow")) ? scheme : Map.of();
    }

    private static boolean compatible(Auth generated, Auth supplied) {
        if (generated instanceof ApiKeyAuth expected && supplied instanceof ApiKeyAuth actual) {
            if (expected.location() != actual.location()) {
                return false;
            }
            // Header names are case-insensitive (RFC 9110); query parameter and cookie names are not.
            return expected.location() == ApiKeyAuth.Location.HEADER
                    ? expected.varName().equalsIgnoreCase(actual.varName())
                    : expected.varName().equals(actual.varName());
        }
        return generated.authType().equals(supplied.authType());
    }

    private static String variable(String name, String suffix) {
        return "${" + name + suffix + "}";
    }

    private static String variableSuffix(String schemeName) {
        return schemeName.replaceAll("[^A-Za-z0-9]+", "_").toUpperCase(Locale.ROOT);
    }
}
