package io.nncdevel.utcp.data.auth;

import java.util.Objects;

/**
 * Authentication with an API key sent in a header, query parameter, or cookie.
 *
 * @param apiKey the API key; usually a variable reference such as {@code ${API_KEY}}
 * @param varName the name of the header, query parameter, or cookie
 * @param location where the key is placed
 */
public record ApiKeyAuth(String apiKey, String varName, Location location) implements Auth {

    /** The value of {@code auth_type}. */
    public static final String TYPE = "api_key";

    /** Default header name used when {@code var_name} is omitted. */
    public static final String DEFAULT_VAR_NAME = "X-Api-Key";

    /** Where an API key is placed in a request. */
    public enum Location {
        /** In an HTTP header. */
        HEADER,
        /** In a query parameter. */
        QUERY,
        /** In a cookie. */
        COOKIE;

        /**
         * Returns the JSON value of the location.
         *
         * @return {@code header}, {@code query}, or {@code cookie}
         */
        public String value() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** Validates the components. */
    public ApiKeyAuth {
        Objects.requireNonNull(apiKey, "apiKey");
        Objects.requireNonNull(varName, "varName");
        Objects.requireNonNull(location, "location");
    }

    @Override
    public String authType() {
        return TYPE;
    }

    @Override
    public String toString() {
        return "ApiKeyAuth[varName=" + varName + ", location=" + location.value() + "]";
    }
}
