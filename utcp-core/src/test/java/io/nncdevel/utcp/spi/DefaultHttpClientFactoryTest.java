package io.nncdevel.utcp.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class DefaultHttpClientFactoryTest {

    @Test
    void defaultsLeaveTheJdkProxySelectorInEffect() {
        HttpClient client = DefaultHttpClientFactory.create().newBuilder().build();

        assertThat(client.proxy()).as("no selector set on the builder, so the JDK default applies").isEmpty();
        assertThat(client.authenticator()).isEmpty();
        assertThat(client.connectTimeout()).contains(Duration.ofSeconds(10));
    }

    @Test
    void configuredSettingsAreAppliedToTheClient() {
        ProxySelector selector = ProxySelector.of(InetSocketAddress.createUnresolved("proxy.example", 3128));
        Authenticator authenticator = new Authenticator() {
        };

        HttpClient client = DefaultHttpClientFactory.builder().proxySelector(selector).authenticator(authenticator)
                .connectTimeout(Duration.ofSeconds(2)).build().newBuilder().build();

        assertThat(client.proxy()).containsSame(selector);
        assertThat(client.authenticator()).isPresent();
        assertThat(client.connectTimeout()).contains(Duration.ofSeconds(2));
    }

    @Test
    void authenticatorAnswersProxyChallengesOnly() throws Exception {
        PasswordAuthentication credentials = new PasswordAuthentication("user", "secret".toCharArray());
        Authenticator userAuthenticator = new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return credentials;
            }
        };
        Authenticator applied = DefaultHttpClientFactory.builder().authenticator(userAuthenticator).build()
                .newBuilder().build().authenticator().orElseThrow();
        URL url = URI.create("https://api.example/").toURL();

        PasswordAuthentication proxyAnswer = applied.requestPasswordAuthenticationInstance("proxy.example", null,
                3128, "https", "realm", "basic", url, Authenticator.RequestorType.PROXY);
        PasswordAuthentication serverAnswer = applied.requestPasswordAuthenticationInstance("api.example", null, 443,
                "https", "realm", "basic", url, Authenticator.RequestorType.SERVER);

        assertThat(proxyAnswer).isSameAs(credentials);
        assertThat(serverAnswer).isNull();
    }

    @Test
    void everyCallReturnsAFreshBuilder() {
        HttpClientFactory factory = DefaultHttpClientFactory.create();
        HttpClient.Builder first = factory.newBuilder();

        first.connectTimeout(Duration.ofSeconds(1));

        assertThat(factory.newBuilder()).isNotSameAs(first);
        assertThat(factory.newBuilder().build().connectTimeout()).contains(Duration.ofSeconds(10));
    }

    @Test
    void invalidSettingsAreRejected() {
        DefaultHttpClientFactory.Builder builder = DefaultHttpClientFactory.builder();

        assertThatThrownBy(() -> builder.connectTimeout(Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> builder.connectTimeout(Duration.ofSeconds(-1))).isInstanceOf(
                IllegalArgumentException.class);
        assertThatThrownBy(() -> builder.proxySelector(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> builder.authenticator(null)).isInstanceOf(NullPointerException.class);
    }
}
