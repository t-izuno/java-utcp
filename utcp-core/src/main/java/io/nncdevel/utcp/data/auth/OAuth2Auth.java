package io.nncdevel.utcp.data.auth;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * OAuth2 client credentials authentication.
 *
 * @param tokenUrl the token endpoint
 * @param clientId the client identifier
 * @param clientSecret the client secret
 * @param scope the requested scope, or {@code null}
 */
public record OAuth2Auth(String tokenUrl, String clientId, String clientSecret, @Nullable String scope)
        implements
            Auth {

    /** The value of {@code auth_type}. */
    public static final String TYPE = "oauth2";

    /** Validates the components. */
    public OAuth2Auth {
        Objects.requireNonNull(tokenUrl, "tokenUrl");
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(clientSecret, "clientSecret");
    }

    @Override
    public String authType() {
        return TYPE;
    }

    @Override
    public String toString() {
        return "OAuth2Auth[tokenUrl=" + tokenUrl + ", clientId=" + clientId + ", scope=" + scope + "]";
    }
}
