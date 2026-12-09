package io.nncdevel.utcp.cli;

import io.nncdevel.utcp.client.UtcpClient;
import java.lang.reflect.Proxy;

/** A caller for protocol methods that never call back into the client: every method throws. */
final class UnsupportedCaller {

    static final UtcpClient INSTANCE = (UtcpClient) Proxy.newProxyInstance(UnsupportedCaller.class.getClassLoader(),
            new Class<?>[]{UtcpClient.class}, (proxy, method, args) -> {
                throw new UnsupportedOperationException(method.getName());
            });

    private UnsupportedCaller() {
    }
}
