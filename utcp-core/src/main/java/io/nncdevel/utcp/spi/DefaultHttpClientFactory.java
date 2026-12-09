package io.nncdevel.utcp.spi;

import java.net.Authenticator;
import java.net.PasswordAuthentication;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * {@link HttpClientFactory} configured with a proxy selector, a proxy authenticator and a connect timeout.
 *
 * <p>
 * Without an explicit proxy selector the builder's proxy is left unset, so the JDK default {@link ProxySelector}
 * applies. It honours the standard networking system properties such as {@code https.proxyHost},
 * {@code https.proxyPort}, {@code http.proxyHost}, {@code http.nonProxyHosts} and {@code java.net.useSystemProxies};
 * see <a href=
 * "https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/net/doc-files/net-properties.html">Networking
 * Properties</a>. Without an authenticator no proxy authentication is attempted. A configured authenticator answers
 * proxy challenges only: server challenges (HTTP 401) get no credentials, because answering them would send the proxy
 * credentials to whatever origin a manual points at. Instances are immutable and safe for concurrent use.
 */
public final class DefaultHttpClientFactory implements HttpClientFactory {

    /** The connect timeout used when none is configured: 10 seconds. */
    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);

    private final @Nullable ProxySelector proxySelector;
    private final @Nullable Authenticator authenticator;
    private final Duration connectTimeout;

    private DefaultHttpClientFactory(Builder builder) {
        this.proxySelector = builder.proxySelector;
        this.authenticator = builder.authenticator;
        this.connectTimeout = builder.connectTimeout;
    }

    /**
     * Creates a factory with the JDK default proxy selector, no proxy authentication and the default connect timeout.
     *
     * @return the factory
     */
    public static DefaultHttpClientFactory create() {
        return builder().build();
    }

    /**
     * Returns a builder initialized with the defaults described on {@link #create()}.
     *
     * @return the builder
     */
    public static Builder builder() {
        return new Builder();
    }

    @Override
    public HttpClient.Builder newBuilder() {
        HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(connectTimeout);
        if (proxySelector != null) {
            builder.proxy(proxySelector);
        }
        if (authenticator != null) {
            builder.authenticator(new ProxyOnlyAuthenticator(authenticator));
        }
        return builder;
    }

    /** Passes proxy authentication challenges to the user's authenticator and refuses every other challenge. */
    private static final class ProxyOnlyAuthenticator extends Authenticator {

        private final Authenticator delegate;

        ProxyOnlyAuthenticator(Authenticator delegate) {
            this.delegate = delegate;
        }

        @Override
        protected @Nullable PasswordAuthentication getPasswordAuthentication() {
            if (getRequestorType() != RequestorType.PROXY) {
                return null;
            }
            return delegate.requestPasswordAuthenticationInstance(getRequestingHost(), getRequestingSite(),
                    getRequestingPort(), getRequestingProtocol(), getRequestingPrompt(), getRequestingScheme(),
                    getRequestingURL(), getRequestorType());
        }
    }

    /** Builder of {@link DefaultHttpClientFactory}. Not safe for concurrent use. */
    public static final class Builder {

        private @Nullable ProxySelector proxySelector;
        private @Nullable Authenticator authenticator;
        private Duration connectTimeout = DEFAULT_CONNECT_TIMEOUT;

        private Builder() {
        }

        /**
         * Sets the proxy selector, replacing the JDK default.
         *
         * @param selector the selector, for example {@code ProxySelector.of(address)} for a single proxy; not null
         * @return this builder
         */
        public Builder proxySelector(ProxySelector selector) {
            this.proxySelector = Objects.requireNonNull(selector, "selector");
            return this;
        }

        /**
         * Sets the authenticator that answers proxy authentication challenges. It is consulted for proxy challenges
         * only; server challenges are refused without calling it.
         *
         * @param proxyAuthenticator the authenticator; not null
         * @return this builder
         */
        public Builder authenticator(Authenticator proxyAuthenticator) {
            this.authenticator = Objects.requireNonNull(proxyAuthenticator, "proxyAuthenticator");
            return this;
        }

        /**
         * Sets the connect timeout.
         *
         * @param timeout the timeout; must be positive
         * @return this builder
         * @throws IllegalArgumentException if the timeout is zero or negative
         */
        public Builder connectTimeout(Duration timeout) {
            if (timeout.isNegative() || timeout.isZero()) {
                throw new IllegalArgumentException("connectTimeout must be positive: " + timeout);
            }
            this.connectTimeout = timeout;
            return this;
        }

        /**
         * Builds the factory.
         *
         * @return the factory
         */
        public DefaultHttpClientFactory build() {
            return new DefaultHttpClientFactory(this);
        }
    }
}
