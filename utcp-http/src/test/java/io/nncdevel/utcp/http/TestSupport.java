package io.nncdevel.utcp.http;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.impl.CorePlugin;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.spi.HttpClientFactory;
import java.lang.reflect.Proxy;
import java.util.Map;

/** Shared fixtures: a registry with the core and HTTP plugins, and a client stand-in the protocols never call. */
final class TestSupport {

    private TestSupport() {
    }

    static UtcpRegistry registry() {
        return UtcpRegistry.of(new CorePlugin(), new HttpPlugin());
    }

    static UtcpRegistry registry(HttpClientFactory factory) {
        return UtcpRegistry.builder().httpClientFactory(factory).plugin(new CorePlugin()).plugin(new HttpPlugin())
                .build();
    }

    static CallTemplate template(UtcpRegistry registry, Map<String, ?> map) {
        return registry.callTemplateFromMap(map);
    }

    /** The protocols ignore the caller, so every method of this stand-in fails. */
    static UtcpClient client() {
        return (UtcpClient) Proxy.newProxyInstance(TestSupport.class.getClassLoader(), new Class<?>[]{UtcpClient.class},
                (proxy, method, args) -> {
                    throw new UnsupportedOperationException(method.getName());
                });
    }
}
