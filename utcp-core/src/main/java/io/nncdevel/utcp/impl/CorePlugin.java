package io.nncdevel.utcp.impl;

import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.data.auth.BasicAuth;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import io.nncdevel.utcp.data.variable.DotEnvVariableLoader;
import io.nncdevel.utcp.registry.MapReader;
import io.nncdevel.utcp.registry.Serializer;
import io.nncdevel.utcp.registry.UtcpPlugin;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Registers the types defined by the core: the {@code api_key}, {@code basic} and {@code oauth2} authentication types,
 * the {@code dotenv} variable loader, and the default repository, search strategy and post-processors.
 */
public final class CorePlugin implements UtcpPlugin {

    /**
     * Converts {@code api_key} authentication; {@code var_name} defaults to {@code X-Api-Key} and {@code location} to
     * {@code header}.
     */
    private static final Serializer<ApiKeyAuth> API_KEY = new Serializer<>() {
        @Override
        public ApiKeyAuth fromMap(MapReader map) {
            String location = map.optEnum("location", ApiKeyAuth.Location.HEADER.value(), Arrays.stream(
                    ApiKeyAuth.Location.values()).map(ApiKeyAuth.Location::value).toArray(String[]::new));
            return new ApiKeyAuth(map.requireString("api_key"), map.optString("var_name",
                    ApiKeyAuth.DEFAULT_VAR_NAME), ApiKeyAuth.Location.fromValue(location));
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
    private static final Serializer<BasicAuth> BASIC = new Serializer<>() {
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
    private static final Serializer<OAuth2Auth> OAUTH2 = new Serializer<>() {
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
    private static final Serializer<DotEnvVariableLoader> DOTENV = new Serializer<>() {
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

    /** Creates the plugin; {@link java.util.ServiceLoader} calls this constructor. */
    public CorePlugin() {
        // The plugin is stateless; everything happens in register.
    }

    @Override
    public void register(UtcpRegistry registry) {
        registry.registerAuth(ApiKeyAuth.TYPE, ApiKeyAuth.class, API_KEY, false);
        registry.registerAuth(BasicAuth.TYPE, BasicAuth.class, BASIC, false);
        registry.registerAuth(OAuth2Auth.TYPE, OAuth2Auth.class, OAUTH2, false);
        registry.registerVariableLoader(DotEnvVariableLoader.TYPE, DotEnvVariableLoader.class,
                DOTENV, false);
        registry.registerToolRepository(InMemToolRepository.TYPE, config -> new InMemToolRepository(), false);
        registry.registerToolSearchStrategy(TagAndDescriptionWordMatchStrategy.TYPE,
                config -> new TagAndDescriptionWordMatchStrategy(config.optDouble("tag_weight",
                        TagAndDescriptionWordMatchStrategy.DEFAULT_TAG_WEIGHT),
                        config.optDouble(
                                "description_weight", TagAndDescriptionWordMatchStrategy.DEFAULT_DESCRIPTION_WEIGHT)),
                false);
        registry.registerToolPostProcessor(FilterDictPostProcessor.TYPE, FilterDictPostProcessor::create, false);
        registry.registerToolPostProcessor(LimitStringsPostProcessor.TYPE, LimitStringsPostProcessor::create, false);
    }
}
