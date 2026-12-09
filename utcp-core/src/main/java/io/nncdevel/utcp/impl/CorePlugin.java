package io.nncdevel.utcp.impl;

import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.data.auth.BasicAuth;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import io.nncdevel.utcp.data.variable.DotEnvVariableLoader;
import io.nncdevel.utcp.registry.UtcpPlugin;
import io.nncdevel.utcp.registry.UtcpRegistry;

/**
 * Registers the types defined by the core: the {@code api_key}, {@code basic} and {@code oauth2} authentication types,
 * the {@code dotenv} variable loader, and the default repository, search strategy and post-processors.
 */
public final class CorePlugin implements UtcpPlugin {

    /** Creates the plugin; {@link java.util.ServiceLoader} calls this constructor. */
    public CorePlugin() {
        // The plugin is stateless; everything happens in register.
    }

    @Override
    public void register(UtcpRegistry registry) {
        registry.registerAuth(ApiKeyAuth.TYPE, ApiKeyAuth.class, CoreSerializers.API_KEY, false);
        registry.registerAuth(BasicAuth.TYPE, BasicAuth.class, CoreSerializers.BASIC, false);
        registry.registerAuth(OAuth2Auth.TYPE, OAuth2Auth.class, CoreSerializers.OAUTH2, false);
        registry.registerVariableLoader(DotEnvVariableLoader.TYPE, DotEnvVariableLoader.class,
                CoreSerializers.DOTENV, false);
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
