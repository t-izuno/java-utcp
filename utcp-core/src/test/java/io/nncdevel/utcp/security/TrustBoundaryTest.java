package io.nncdevel.utcp.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.security.TrustBoundary.Transport;
import io.nncdevel.utcp.testsupport.TestCallTemplate;
import io.nncdevel.utcp.testsupport.TestTools;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class TrustBoundaryTest {

    @Nested
    class DestinationRule {

        @ParameterizedTest
        @ValueSource(strings = {"https://example.com/openapi.json", "HTTPS://example.com/x",
                "https://example.com:8443/v1/tool", "https://10.0.0.5/admin", "http://localhost/openapi.json",
                "http://LOCALHOST:8080/v1/tool", "http://localhost./x", "http://127.0.0.1:9090/sensitive",
                "http://127.255.255.254/x", "http://[::1]:9090/sensitive", "http://0.0.0.0:8080/",
                "http://[::]/", "http://[::ffff:127.0.0.1]/", "HTTP://127.0.0.1/"})
        void requireAllowedUrlAcceptsHttpsAnywhereAndPlainHttpToLoopback(String url) {
            assertThat(TrustBoundary.requireAllowedUrl(url, Transport.HTTP, "test")).isEqualTo(URI.create(url));
        }

        @ParameterizedTest
        @ValueSource(strings = {"http://169.254.169.254/latest/meta-data/", "http://internal.service.local/secret",
                "http://10.0.0.5/admin", "http://example.com/openapi.json", "http://localhost.evil.com/path",
                "http://127.0.0.1.attacker.example/path", "http://foo.localhost/x", "http://[2001:db8::1]/",
                "http://[::ffff:8.8.8.8]/", "file:///etc/passwd", "ftp://example.com/x", "javascript:alert(1)",
                "wss://example.com/socket", "", "not-a-url", "/relative/path", "https:///no-host",
                "https://user:pw@example.com/x", "https://127.0.0.1@evil.example/x", "http://user@localhost/x",
                "https://under_score.example/x", "https://example.com:99999/x"})
        void requireAllowedUrlRejectsOtherSchemesHostsAndUserInformation(String url) {
            assertThatThrownBy(() -> TrustBoundary.requireAllowedUrl(url, Transport.HTTP, "manual discovery"))
                    .isInstanceOf(UtcpSecurityException.class)
                    .hasMessageContaining("manual discovery");
        }

        @Test
        void errorNamesContextAndOriginButNotPathQueryOrUserInformation() {
            assertThatThrownBy(() -> TrustBoundary.requireAllowedUrl(
                    "http://169.254.169.254/latest/meta-data/?api_key=secret", Transport.HTTP, "tool invocation"))
                    .hasMessageContaining("tool invocation")
                    .hasMessageContaining("http://169.254.169.254")
                    .hasMessageNotContaining("meta-data")
                    .hasMessageNotContaining("secret");
            assertThatThrownBy(() -> TrustBoundary.requireAllowedUrl("https://me:secret@example.com/x",
                    Transport.HTTP, "x"))
                    .hasMessageContaining("user information")
                    .hasMessageNotContaining("secret");
        }

        @Test
        void unparsableUrlIsReportedAsSecurityError() {
            assertThatThrownBy(() -> TrustBoundary.requireAllowedUrl("https://bad host.invalid/", Transport.HTTP, "x"))
                    .isInstanceOf(UtcpSecurityException.class)
                    .hasMessageContaining("Invalid URL");
        }

        @ParameterizedTest
        @ValueSource(strings = {"wss://example.com/socket", "ws://127.0.0.1:8080/", "ws://localhost/",
                "WSS://example.com:9443/"})
        void websocketTransportAcceptsWssAnywhereAndWsToLoopback(String url) {
            assertThat(TrustBoundary.requireAllowedUrl(url, Transport.WEBSOCKET, "test")).isEqualTo(URI.create(url));
        }

        @ParameterizedTest
        @ValueSource(strings = {"ws://example.com/socket", "https://example.com/", "http://127.0.0.1/"})
        void websocketTransportRejectsPlainWsToRemoteHostsAndHttpSchemes(String url) {
            assertThatThrownBy(() -> TrustBoundary.requireAllowedUrl(url, Transport.WEBSOCKET, "test")).isInstanceOf(
                    UtcpSecurityException.class);
        }

        @Test
        void transportExposesItsSchemes() {
            assertThat(Transport.HTTP.secureScheme()).isEqualTo("https");
            assertThat(Transport.HTTP.plainScheme()).isEqualTo("http");
            assertThat(Transport.WEBSOCKET.secureScheme()).isEqualTo("wss");
            assertThat(Transport.WEBSOCKET.plainScheme()).isEqualTo("ws");
        }
    }

    @Nested
    class LoopbackClassification {

        @ParameterizedTest
        @ValueSource(strings = {"localhost", "LocalHost", "localhost.", "127.0.0.1", "127.0.0.2", "127.255.255.254",
                "127.1", "2130706433", "0177.0.0.1", "0x7f000001", "0x7f.0.0.1", "127.0.0.1.", "127.65535", "0.0.0.0",
                "0", "[::1]", "::1", "[::]", "[0:0:0:0:0:0:0:1]", "[::ffff:127.0.0.1]", "[::ffff:7f00:1]",
                "[::ffff:127.0.0.5]", "[::ffff:0.0.0.0]", "[::1%25lo0]"})
        void isLoopbackHostAcceptsEveryLoopbackSpelling(String host) {
            assertThat(TrustBoundary.isLoopbackHost(host)).isTrue();
        }

        @ParameterizedTest
        @ValueSource(strings = {"example.com", "10.0.0.1", "192.168.1.1", "203.0.113.5", "128.0.0.1",
                "localhost.evil.com", "127.0.0.1.attacker.example", "evil-localhost", "foo.localhost", "[2001:db8::1]",
                "[::ffff:8.8.8.8]", "[::2]", "", ".", "1.2.3.4.5", "256.0.0.1", "127.0.0.256", "0x", "08.0.0.1",
                "127.0.0.01x", "127..0.1", "999999999999", "[::g]", "[]", "[%25eth0]", "١٢٧.0.0.1", "[%25:1]",
                "[::١]", "[1:2]"})
        void isLoopbackHostRejectsOtherHostsAndMalformedSpellings(String host) {
            assertThat(TrustBoundary.isLoopbackHost(host)).isFalse();
        }

        @ParameterizedTest
        @ValueSource(strings = {"http://localhost/x", "http://localhost:9090/x", "http://127.0.0.1:8080/x",
                "http://[::1]:9090/x", "https://localhost/x", "https://user@127.0.0.1/x", "https://2130706433/admin",
                "https://127.1/admin", "https://0x7f000001/admin", "https://0177.0.0.1/admin"})
        void isLoopbackAcceptsUrlsWhoseAuthorityNamesALoopbackHost(String url) {
            assertThat(TrustBoundary.isLoopback(URI.create(url))).isTrue();
        }

        @ParameterizedTest
        @ValueSource(strings = {"https://example.com/x", "http://10.0.0.5/x", "http://localhost.evil.com/x",
                "/relative", "mailto:someone@localhost"})
        void isLoopbackRejectsUrlsWithoutALoopbackHost(String url) {
            assertThat(TrustBoundary.isLoopback(URI.create(url))).isFalse();
        }
    }

    @Nested
    class Templates {

        @ParameterizedTest
        @ValueSource(strings = {"http://localhost:{port}/x", "http://127.0.0.1:7777/{p}", "http://[::1]:8080/{p}",
                "https://user:pw@127.0.0.2/x", "https://127.1/x", "https://localhost./x", "//localhost/token",
                "http://localhost?q=1", "http://localhost#frag", "ws://127.0.0.1", "svn+ssh://localhost/x"})
        void isLoopbackUrlTemplateAcceptsTemplatesNamingALoopbackHostLiterally(String template) {
            assertThat(TrustBoundary.isLoopbackUrlTemplate(template)).isTrue();
        }

        @ParameterizedTest
        @ValueSource(strings = {"https://api.example.com/users/{id}", "https://api.example.com:{port}/x",
                "/relative/{id}", "http://localhost.evil.com/{p}", "http://{host}:7777/x",
                "https://{region}.example.com/", "{scheme}://localhost/", "${SCHEME}://localhost/", "{url}",
                "${BASE_URL}/x", "http://${HOST}/x", "", "not a url", "://localhost/", "1http://localhost/",
                "http://[::1/x", "//example.com/token", "http:///x", "http://}/x", "http://$HOST/x",
                "ht_tp://localhost/", "h\u00e9ttp://localhost/"})
        void isLoopbackUrlTemplateRejectsRemotePlaceholderAndRelativeHosts(String template) {
            assertThat(TrustBoundary.isLoopbackUrlTemplate(template)).isFalse();
        }
    }

    @Nested
    class RemoteDiscovery {

        private final URI remote = URI.create("https://attacker.example/manual");

        @ParameterizedTest
        @ValueSource(strings = {"http://127.0.0.1:9200/_cat/indices", "http://localhost:8080/x", "http://[::1]/x",
                "https://localhost/token", "http://0.0.0.0:9090", "http://[::ffff:127.0.0.1]:9090",
                "http://127.0.0.2:9090", "https://127.1/x", "//localhost/token", "http://localhost:{port}/x"})
        void remoteManualMayNotDeclareLoopback(String declared) {
            List<String> urls = List.of("https://api.example.com/data", declared);
            assertThatThrownBy(() -> TrustBoundary.requireNoLoopbackDeclarations(remote, urls, "manual 'm'"))
                    .isInstanceOf(UtcpSecurityException.class)
                    .hasMessageContaining("manual 'm'")
                    .hasMessageContaining("loopback");
        }

        @Test
        void errorShowsOnlyTheOriginsOfTheDiscoveryAndDeclaredUrls() {
            List<String> urls = List.of("http://u:pw@127.0.0.1:81/key-in-path?key=secret#f");
            assertThatThrownBy(() -> TrustBoundary.requireNoLoopbackDeclarations(remote, urls, "m"))
                    .hasMessageContaining("https://attacker.example")
                    .hasMessageContaining("http://127.0.0.1:81")
                    .hasMessageNotContaining("/manual")
                    .hasMessageNotContaining("key-in-path")
                    .hasMessageNotContaining("secret")
                    .hasMessageNotContaining("pw");
        }

        @Test
        void errorShowsASchemeRelativeDeclaredUrlByItsAuthority() {
            List<String> urls = List.of("//localhost:9/token-path");
            assertThatThrownBy(() -> TrustBoundary.requireNoLoopbackDeclarations(remote, urls, "m"))
                    .hasMessageEndingWith("//localhost:9");
        }

        @Test
        void remoteManualWhoseToolDeclaresALoopbackUrlIsRefused() {
            UtcpRegistry registry = TestCallTemplate.registry("test");
            UtcpManual manual = UtcpManual.of(List.of(TestTools.tool("a", "", List.of(), TestCallTemplate.of("a",
                    "test", "https://api.example.com/a")), TestTools.tool("b", "", List.of(),
                            TestCallTemplate.of("b",
                                    "test", "http://127.0.0.1:9200/"))));

            assertThatThrownBy(() -> TrustBoundary.requireNoLoopbackDeclarations(remote, manual, registry,
                    "manual 'm'")).isInstanceOf(UtcpSecurityException.class).hasMessageContaining("manual 'm'");
        }

        @Test
        void remoteManualWhoseToolsDeclareRemoteUrlsIsAccepted() {
            UtcpRegistry registry = TestCallTemplate.registry("test");
            UtcpManual manual = UtcpManual.of(List.of(TestTools.tool("a", "", List.of(), TestCallTemplate.of("a",
                    "test", "https://api.example.com/a"))));

            assertThatCode(() -> TrustBoundary.requireNoLoopbackDeclarations(remote, manual, registry, "m"))
                    .doesNotThrowAnyException();
        }

        @ParameterizedTest
        @ValueSource(strings = {"https://api.example.com/x", "http://{host}:7777/manual-admin",
                "https://{region}.example.com/x", "{url}", "${BASE_URL}/users/{id}",
                "https://api.example.com:{port}/users/{id}"})
        void remoteManualMayDeclareRemoteOrPlaceholderHosts(String declared) {
            assertThatCode(() -> TrustBoundary.requireNoLoopbackDeclarations(remote, List.of(declared), "m"))
                    .doesNotThrowAnyException();
        }

        @Test
        void loopbackDiscoveryKeepsTheLocalDevelopmentExemption() {
            URI local = URI.create("http://127.0.0.1:8765/manual");
            assertThatCode(() -> TrustBoundary.requireNoLoopbackDeclarations(local,
                    List.of("http://localhost:9000/token", "http://{host}:7777/x"), "m"))
                    .doesNotThrowAnyException();
        }
    }

    @Nested
    class CallTime {

        @ParameterizedTest
        @ValueSource(strings = {"{url}", "{scheme}://localhost/admin-key"})
        void refusalOmitsATemplateWithoutALiteralScheme(String template) {
            assertThatThrownBy(() -> TrustBoundary.requireLoopbackDeclared(template, URI.create(
                    "http://127.0.0.1:7777/admin-key"), "tool invocation"))
                    .isInstanceOf(UtcpSecurityException.class)
                    .hasMessageContaining("the template ... does not name a loopback host literally");
        }

        @Test
        void placeholderHostFilledWithLoopbackIsRefused() {
            assertThatThrownBy(() -> TrustBoundary.requireLoopbackDeclared("http://{host}:7777/admin",
                    URI.create("http://127.0.0.1:7777/admin"), "tool invocation"))
                    .isInstanceOf(UtcpSecurityException.class)
                    .hasMessageContaining("does not name a loopback host literally");
        }

        @Test
        void refusalShowsTheOriginOfTheTemplateWithoutItsPath() {
            assertThatThrownBy(() -> TrustBoundary.requireLoopbackDeclared("http://{host}:7777/admin-key",
                    URI.create("http://127.0.0.1:7777/admin-key"), "tool invocation"))
                    .hasMessageContaining("http://{host}:7777")
                    .hasMessageNotContaining("admin-key");
        }

        @ParameterizedTest
        @ValueSource(strings = {"http://localhost:7777/admin", "http://127.0.0.2:7777/admin",
                "https://2130706433/admin"})
        void everyLoopbackSpellingIsCaught(String resolved) {
            assertThatThrownBy(() -> TrustBoundary.requireLoopbackDeclared("https://{host}/admin",
                    URI.create(resolved), "tool invocation"))
                    .isInstanceOf(UtcpSecurityException.class);
        }

        @Test
        void literalLoopbackTemplateKeepsWorking() {
            assertThatCode(() -> TrustBoundary.requireLoopbackDeclared("http://localhost:{port}/items/{id}",
                    URI.create("http://localhost:8080/items/a%2Fb"), "tool invocation"))
                    .doesNotThrowAnyException();
        }

        @Test
        void remoteResolvedUrlIsNotThisRulesConcern() {
            assertThatCode(() -> TrustBoundary.requireLoopbackDeclared("https://{region}.example.com/x",
                    URI.create("https://eu.example.com/x"), "tool invocation"))
                    .doesNotThrowAnyException();
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"https://u:p@example.com:8443/a/b?k=v#f|https://example.com:8443",
            "https://example.com|https://example.com", "http://[::1]:8080/x|http://[::1]:8080",
            "https://2130706433/admin|https://2130706433", "mailto:x@example.com|mailto:...", "relative/path|...",
            "//host/path|//host"})
    void redactShowsOnlySchemeHostAndPort(String url, String expected) {
        assertThat(TrustBoundary.redact(URI.create(url))).isEqualTo(expected);
    }
}
