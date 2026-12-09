package io.nncdevel.utcp.impl;

import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.data.auth.BasicAuth;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import io.nncdevel.utcp.data.variable.DotEnvVariableLoader;
import io.nncdevel.utcp.registry.MapReader;
import io.nncdevel.utcp.registry.Serializer;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Serializers of the authentication and variable loader types defined by the core. */
final class CoreSerializers {

    private CoreSerializers() {
    }

    /**
     * Converts {@code api_key} authentication; {@code var_name} defaults to {@code X-Api-Key} and {@code location} to
     * {@code header}.
     */
    static final Serializer<ApiKeyAuth> API_KEY = new Serializer<>() {
        @Override
        public ApiKeyAuth fromMap(MapReader map) {
            String location = map.optEnum("location", "header", "header", "query", "cookie");
            return new ApiKeyAuth(map.requireString("api_key"), map.optString("var_name",
                    ApiKeyAuth.DEFAULT_VAR_NAME), ApiKeyAuth.Location.valueOf(location.toUpperCase(Locale.ROOT)));
        }

        @Override
        public Map<String, Object> toMap(ApiKeyAuth value, UtcpRegistry registry) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("api_key", value.apiKey());
            map.put("var_name", value.varName());
            map.put("location", value.location().value());
            return map;
        }
    };

    /** Converts {@code basic} authentication. */
    static final Serializer<BasicAuth> BASIC = new Serializer<>() {
        @Override
        public BasicAuth fromMap(MapReader map) {
            return new BasicAuth(map.requireString("username"), map.requireString("password"));
        }

        @Override
        public Map<String, Object> toMap(BasicAuth value, UtcpRegistry registry) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("username", value.username());
            map.put("password", value.password());
            return map;
        }
    };

    /** Converts {@code oauth2} client credentials authentication; {@code scope} is optional. */
    static final Serializer<OAuth2Auth> OAUTH2 = new Serializer<>() {
        @Override
        public OAuth2Auth fromMap(MapReader map) {
            return new OAuth2Auth(map.requireString("token_url"), map.requireString("client_id"),
                    map.requireString("client_secret"), map.optString("scope"));
        }

        @Override
        public Map<String, Object> toMap(OAuth2Auth value, UtcpRegistry registry) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("token_url", value.tokenUrl());
            map.put("client_id", value.clientId());
            map.put("client_secret", value.clientSecret());
            map.put("scope", value.scope());
            return map;
        }
    };

    /** Converts the {@code dotenv} variable loader. */
    static final Serializer<DotEnvVariableLoader> DOTENV = new Serializer<>() {
        @Override
        public DotEnvVariableLoader fromMap(MapReader map) {
            return new DotEnvVariableLoader(map.requireString("env_file_path"));
        }

        @Override
        public Map<String, Object> toMap(DotEnvVariableLoader value, UtcpRegistry registry) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("env_file_path", value.envFilePath());
            return map;
        }
    };
}
