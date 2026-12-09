package io.nncdevel.utcp.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class SseProtocolTest {

    /** Two events whose data fills half of the 16 MiB total limit each. */
    private static final String LIMIT_FILLING_EVENTS = ("data: " + "a".repeat(HttpResponses.MAX_BODY_SIZE / 2) + "\n\n")
            .repeat(2);

    private final UtcpRegistry registry = TestSupport.registry();

    private final SseCommunicationProtocol protocol = new SseCommunicationProtocol(registry);

    private CallTemplate template(String url, Map<String, Object> extra) {
        Map<String, Object> map = new LinkedHashMap<>(extra);
        map.put("name", "events");
        map.put("call_template_type", "sse");
        map.put("url", url);
        map.putIfAbsent("retry_timeout", 1);
        return TestSupport.template(registry, map);
    }

    private List<Object> call(CallTemplate template, Map<String, ?> args) {
        return protocol.callTool(TestSupport.client(), "events.tool", args, template);
    }

    @Test
    void collectedEventsOfExactlySixteenMebiCharactersInTotalAreReturned() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.chunk(LIMIT_FILLING_EVENTS);
            connection.end();
        })) {
            assertThat(call(template(server.url("/e"), Map.of()), Map.of())).hasSize(2);
        }
    }

    @Test
    void collectedEventsOneCharacterOverSixteenMebiCharactersInTotalFailTheCall() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.chunk(LIMIT_FILLING_EVENTS + "data: b\n\n");
            connection.end();
        })) {
            assertThatThrownBy(() -> call(template(server.url("/e"), Map.of()), Map.of())).isInstanceOf(
                    UtcpException.class).hasMessageContaining("longer than 16777216 characters in total");
        }
    }

    @Test
    void streamedEventsMayExceedSixteenMebiCharactersInTotal() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.chunk(LIMIT_FILLING_EVENTS + "data: b\n\n");
            connection.end();
        });
                ToolStream stream = protocol.callToolStreaming(TestSupport.client(), "events.tool", Map.of(), template(
                        server.url("/e"), Map.of()))) {
            List<Object> events = new ArrayList<>();
            stream.forEachRemaining(events::add);

            assertThat(events).hasSize(3).last().isEqualTo("b");
        }
    }

    @Test
    void eventStreamDeclaredInAnotherCharsetIsStillReadAsUtf8() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream; charset=ISO-8859-1");
            connection.chunk("data: caf\u00e9\n\n");
            connection.end();
        })) {
            assertThat(call(template(server.url("/e"), Map.of()), Map.of())).containsExactly("caf\u00e9");
        }
    }

    @Test
    void jsonEventDataIsParsed() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.chunk("data: {\"v\": 1}\n\n");
            connection.end();
        })) {
            assertThat(call(template(server.url("/e"), Map.of()), Map.of())).containsExactly(Map.of("v", 1));
        }
    }

    @Test
    void eventDataThatIsNotJsonIsReturnedAsText() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.chunk("data: plain text\n\n");
            connection.end();
        })) {
            assertThat(call(template(server.url("/e"), Map.of()), Map.of())).containsExactly("plain text");
        }
    }

    @Test
    void dataLinesEndedByCarriageReturnsAreJoinedWithLineFeeds() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.chunk("data: line1\rdata: line2\r\r");
            connection.end();
        })) {
            assertThat(call(template(server.url("/e"), Map.of()), Map.of())).containsExactly("line1\nline2");
        }
    }

    @Test
    void leadingByteOrderMarkAndCommentsAreIgnoredAndCrlfEndsLines() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream; charset=utf-8");
            connection.chunk("\uFEFF: comment\r\nevent: update\r\ndata: 1\r\nid: 1\r\n\r\n");
            connection.end();
        })) {
            assertThat(call(template(server.url("/e"), Map.of()), Map.of())).containsExactly(1);
        }
    }

    @Test
    void dataFieldWithoutAValueGivesAnEmptyString() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.chunk("data\n\n");
            connection.end();
        })) {
            assertThat(call(template(server.url("/e"), Map.of()), Map.of())).containsExactly("");
        }
    }

    @Test
    void requestFillsThePathSendsTheRestAsQueryAndAcceptsAnEventStream() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.end();
        })) {
            call(template(server.url("/events/{stream}"), Map.of()), Map.of("stream", "s1", "since", 5));

            assertThat(server.requests()).singleElement().satisfies(request -> {
                assertThat(request.get(":request")).startsWith("GET /events/s1?since=5 ");
                assertThat(request.get("Accept")).isEqualTo("text/event-stream");
            });
        }
    }

    @Test
    void eventLongerThanSixteenMebiCharactersFailsTheCall() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.chunk("data:" + "a".repeat(SseEventReader.MAX_EVENT_CHARS - 4) + "\n\n");
            connection.end();
        })) {
            assertThatThrownBy(() -> call(template(server.url("/e"), Map.of()), Map.of())).isInstanceOf(
                    UtcpException.class).hasMessageContaining("blank-line delimiter");
            assertThat(server.requests()).hasSize(1);
        }
    }

    @Test
    void eventTypeFiltersEventsAndUntypedEventsAreMessages() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.chunk("event: heartbeat\ndata: 0\n\ndata: 1\n\nevent: message\ndata: 2\n\n");
            connection.end();
        })) {
            assertThat(call(template(server.url("/e"), Map.of("event_type", "message")), Map.of())).containsExactly(1,
                    2);
            assertThat(call(template(server.url("/e"), Map.of("event_type", "heartbeat")), Map.of())).containsExactly(
                    0);
        }
    }

    @Test
    void droppedStreamReconnectsWithLastEventIdAndServerRetry() throws Exception {
        try (RawServer server = new RawServer(RawServer.inTurn(connection -> {
            connection.head(200, "text/event-stream");
            connection.chunk("retry: 5\nid: 41\ndata: \"first\"\n\nid: 42\n\n");
        }, connection -> {
            connection.head(200, "text/event-stream");
            connection.chunk("id\n\n");
        }, connection -> {
            connection.head(200, "text/event-stream");
            connection.chunk("data: \"second\"\n\n");
            connection.end();
        }))) {
            // A retry_timeout of a minute would make the test hang if the server's retry value were ignored.
            List<Object> values = call(template(server.url("/e"), Map.of("retry_timeout", 60_000)), Map.of());

            assertThat(values).containsExactly("first", "second");
            assertThat(server.requests()).hasSize(3);
            assertThat(server.requests().get(1).get("Last-Event-ID")).isEqualTo("42");
            // The empty id of the second connection reset the last event id, so no header is sent.
            assertThat(server.requests().get(2).get("Last-Event-ID")).isNull();
        }
    }

    @Test
    void failedReconnectHandshakeCountsAsAnAttemptAndIsRetried() throws Exception {
        try (RawServer server = new RawServer(RawServer.inTurn(connection -> {
            connection.head(200, "text/event-stream");
            connection.chunk("data: 0\n\n");
        }, connection -> {
            connection.head(503, "text/plain");
            connection.chunk("busy");
            connection.end();
        }, connection -> {
            connection.head(200, "text/event-stream");
            connection.chunk("data: 2\n\n");
            connection.end();
        }))) {
            assertThat(call(template(server.url("/e"), Map.of()), Map.of())).containsExactly(0, 2);
            assertThat(server.requests()).hasSize(3);
        }
    }

    @Test
    void reconnectsStopAfterFiveAttempts() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.chunk("data: " + index + "\n\n");
        })) {
            CallTemplate template = template(server.url("/e"), Map.of());

            try (ToolStream stream = protocol.callToolStreaming(TestSupport.client(), "events.tool", Map.of(),
                    template)) {
                assertThat(Stream.generate(stream::next).limit(6)).containsExactly(0, 1, 2, 3, 4, 5);
                assertThatThrownBy(stream::hasNext).isInstanceOf(UtcpException.class).hasMessageContaining(
                        "5 reconnects failed");
            }
            assertThat(server.requests()).hasSize(SseEventStream.MAX_RECONNECT_ATTEMPTS + 1);
        }
    }

    @Test
    void droppedStreamFailsWhenReconnectIsOff() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.chunk("data: 1\n\n");
        })) {
            assertThatThrownBy(() -> call(template(server.url("/e"), Map.of("reconnect", false)), Map.of()))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("connection lost");
            assertThat(server.requests()).hasSize(1);
        }
    }

    @Test
    void callWithABodyIsAPostAndIsNeverReissued() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.chunk("data: 1\n\n");
        })) {
            CallTemplate template = template(server.url("/e"), Map.of("body_field", "filter", "header_fields", List.of(
                    "X-Level")));

            assertThatThrownBy(() -> call(template, Map.of("filter", Map.of("level", "warn"), "X-Level", "warn")))
                    .isInstanceOf(UtcpException.class);

            assertThat(server.requests()).hasSize(1);
            Map<String, String> request = server.requests().getFirst();
            assertThat(request.get(":request")).startsWith("POST /e ");
            assertThat(request.get(":body")).isEqualTo("{\"level\":\"warn\"}");
            assertThat(request.get("X-Level")).isEqualTo("warn");
        }
    }

    @Test
    void callWithoutTheBodyArgumentIsAGetWithTheStaticHeaders() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.end();
        })) {
            call(template(server.url("/e"), Map.of("body_field", "filter", "headers", Map.of("X-Static", "s"))),
                    Map.of());

            assertThat(server.requests()).singleElement().satisfies(request -> {
                assertThat(request.get(":request")).startsWith("GET /e ");
                assertThat(request.get("X-Static")).isEqualTo("s");
            });
        }
    }

    @Test
    void interruptedCallFailsAndKeepsTheInterrupt() {
        UtcpRegistry fakeRegistry = TestSupport.registry(FakeHttpClient.interrupting().factory());
        CallTemplate template = TestSupport.template(fakeRegistry, Map.of("name", "events", "call_template_type",
                "sse", "url", "https://api.example.com/e"));
        SseCommunicationProtocol fakeProtocol = new SseCommunicationProtocol(fakeRegistry);

        assertThatThrownBy(() -> fakeProtocol.callTool(TestSupport.client(), "events.tool", Map.of(), template))
                .isInstanceOf(UtcpException.class).hasMessage("Call of tool 'events.tool' was interrupted");
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void responseThatIsNotAnEventStreamFailsImmediately() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/json");
            connection.chunk("{}");
            connection.end();
        })) {
            assertThatThrownBy(() -> call(template(server.url("/e"), Map.of()), Map.of())).isInstanceOf(
                    UtcpException.class).hasMessageContaining("text/event-stream");
            assertThat(server.requests()).hasSize(1);
        }
    }

    @Test
    void errorStatusOnTheFirstRequestFailsImmediately() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(401, "text/plain");
            connection.chunk("denied");
            connection.end();
        })) {
            assertThatThrownBy(() -> call(template(server.url("/e"), Map.of()), Map.of())).isInstanceOf(
                    UtcpException.class).hasMessageContaining("401").hasMessageContaining("denied");
            assertThat(server.requests()).hasSize(1);
        }
    }

    @Test
    void unreachableServerFailsImmediately() throws Exception {
        String url;
        try (RawServer closed = new RawServer((index, headers, connection) -> {
        })) {
            url = closed.url("/e");
        }
        CallTemplate template = template(url, Map.of());

        assertThatThrownBy(() -> call(template, Map.of())).isInstanceOf(UtcpException.class);
    }

    @Test
    void closingTheStreamEarlyClosesTheConnection() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.chunkUntilClientCloses("data: 1\n\n");
        })) {
            ToolStream stream = protocol.callToolStreaming(TestSupport.client(), "events.tool", Map.of(), template(
                    server.url("/e"), Map.of()));
            stream.next();

            stream.close();

            assertThat(server.clientClosedWithin(Duration.ofSeconds(5))).isTrue();
            assertThat(server.requests()).hasSize(1);
        }
    }

    @Test
    void closedStreamHasNoMoreEventsAndMayBeClosedAgain() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.chunk("data: 1\n\ndata: 2\n\n");
        })) {
            ToolStream stream = protocol.callToolStreaming(TestSupport.client(), "events.tool", Map.of(), template(
                    server.url("/e"), Map.of()));
            stream.next();

            stream.close();
            stream.close();

            assertThat(stream.hasNext()).isFalse();
        }
    }

    @Test
    void otherTemplateTypesAreRejected() {
        CallTemplate http = TestSupport.template(registry, Map.of("call_template_type", "http", "url", "https://x"));

        assertThatThrownBy(() -> call(http, Map.of())).isInstanceOf(IllegalArgumentException.class);
    }
}
