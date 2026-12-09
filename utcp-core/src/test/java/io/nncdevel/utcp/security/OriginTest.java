package io.nncdevel.utcp.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OriginTest {

    @ParameterizedTest
    @CsvSource({"http://x/,http://x:80/", "http://x:80/,http://x/", "https://api.example.com/,"
            + "https://api.example.com:443/", "https://api.example.com:443/x,https://api.example.com/y",
            "HTTPS://Example.COM/,https://example.com/", "ws://x/,ws://x:80/", "wss://x/,wss://x:443/"})
    void isSameOriginOfUrlsDifferingOnlyInDefaultPortCasePathIsTrue(String a, String b) {
        assertThat(Origin.isSameOrigin(URI.create(a), URI.create(b))).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"https://x/,https://x:8443/", "http://x/,https://x/", "https://x/,https://y/",
            "https://x:443/,http://x:80/", "https://x/,https://x:99999/", "https://x:65536/,https://x/",
            "https://x/,https://x:abc/", "https://x/,relative", "ftp://x/,ftp://x/", "https://x/,mailto:a@x"})
    void isSameOriginOfDistinctOrUndeterminableOriginsIsFalse(String a, String b) {
        assertThat(Origin.isSameOrigin(URI.create(a), URI.create(b))).isFalse();
    }

    @Test
    void ofFillsInTheDefaultPortAndLowerCasesSchemeAndHost() {
        assertThat(Origin.of(URI.create("HTTPS://Example.com/x"))).contains(new Origin("https", "example.com", 443));
    }

    @Test
    void ofKeepsAnExplicitPortOfASchemeWithoutDefault() {
        assertThat(Origin.of(URI.create("ftp://x:21/"))).contains(new Origin("ftp", "x", 21));
    }

    @Test
    void ofASchemeWithoutDefaultPortAndWithoutExplicitPortIsEmpty() {
        assertThat(Origin.of(URI.create("ftp://x/"))).isEmpty();
    }
}
