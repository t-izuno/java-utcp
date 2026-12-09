package io.nncdevel.utcp.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.json.JsonCodec;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SseEventStreamTest {

    private final JsonCodec codec = TestSupport.registry().jsonCodec();

    private final List<Long> waits = new ArrayList<>();

    /** A body that delivers the text and then fails, as a dropped connection does. */
    private static InputStream droppedAfter(String text) {
        return new SequenceInputStream(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)),
                new InputStream() {
                    @Override
                    public int read() throws IOException {
                        throw new IOException("connection reset");
                    }

                    @Override
                    public int read(byte[] buffer, int offset, int length) throws IOException {
                        throw new IOException("connection reset");
                    }
                });
    }

    /** A body that delivers the text, ends cleanly, and records whether it was closed. */
    private static final class CompleteBody extends ByteArrayInputStream {

        private boolean closed;

        CompleteBody(String text) {
            super(text.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static SseEventStream.Connector connectionsInTurn(InputStream... bodies) {
        AtomicInteger connections = new AtomicInteger();
        return lastEventId -> bodies[connections.getAndIncrement()];
    }

    private static SseEventStream.Connector connectorsInTurn(SseEventStream.Connector... connectors) {
        AtomicInteger connections = new AtomicInteger();
        return lastEventId -> connectors[connections.getAndIncrement()].connect(lastEventId);
    }

    private static List<Object> drain(SseEventStream stream) {
        List<Object> values = new ArrayList<>();
        stream.forEachRemaining(values::add);
        return values;
    }

    @ParameterizedTest
    @CsvSource({"5, 5", "60000, 60000", "60001, 60000", "3600000, 60000"})
    void reconnectWaitsForTheServerRetryButAtMostAMinute(long retry, long expectedWait) throws Exception {
        SseEventStream stream = new SseEventStream(connectionsInTurn(droppedAfter("retry: " + retry
                + "\ndata: 1\n\n"), new CompleteBody("data: 2\n\n")), codec, null, true, 1, waits::add,
                SseEventStream.NO_TOTAL_LIMIT);

        assertThat(drain(stream)).containsExactly(1, 2);
        assertThat(waits).containsExactly(expectedWait);
    }

    @Test
    void eventOverTheLimitClosesTheConnection() throws Exception {
        CompleteBody body = new CompleteBody("data:" + "a".repeat(SseEventReader.MAX_EVENT_CHARS - 4) + "\n\n");
        SseEventStream stream = new SseEventStream(lastEventId -> body, codec, null, true, 1, waits::add,
                SseEventStream.NO_TOTAL_LIMIT);

        assertThatThrownBy(stream::hasNext).isInstanceOf(UtcpException.class);

        assertThat(body.closed).isTrue();
    }

    @Test
    void eventOverTheLimitEndsTheStreamWithoutReconnecting() throws Exception {
        CompleteBody body = new CompleteBody("data:" + "a".repeat(SseEventReader.MAX_EVENT_CHARS - 4) + "\n\n");
        SseEventStream stream = new SseEventStream(lastEventId -> body, codec, null, true, 1, waits::add,
                SseEventStream.NO_TOTAL_LIMIT);
        assertThatThrownBy(stream::hasNext).isInstanceOf(UtcpException.class);

        assertThat(stream.hasNext()).isFalse();
        assertThat(waits).isEmpty();
    }

    @Test
    void eventsWhoseDataFillsTheTotalLimitExactlyAreDelivered() throws Exception {
        SseEventStream stream = new SseEventStream(lastEventId -> new CompleteBody("data: ab\n\ndata: c\n\n"),
                codec, null, false, 1, waits::add, 3);

        assertThat(drain(stream)).containsExactly("ab", "c");
    }

    @Test
    void eventOneCharacterOverTheTotalLimitFailsAndClosesTheConnection() throws Exception {
        CompleteBody body = new CompleteBody("data: ab\n\ndata: cd\n\n");
        SseEventStream stream = new SseEventStream(lastEventId -> body, codec, null, false, 1, waits::add, 3);
        assertThat(stream.next()).isEqualTo("ab");

        assertThatThrownBy(stream::hasNext).isInstanceOf(UtcpException.class).hasMessageContaining("in total");
        assertThat(body.closed).isTrue();
    }

    @Test
    void nextAfterTheLastEventThrowsNoSuchElement() throws Exception {
        SseEventStream stream = new SseEventStream(lastEventId -> new CompleteBody("data: 1\n\n"), codec, null, false,
                1, waits::add, SseEventStream.NO_TOTAL_LIMIT);
        assertThat(stream.next()).isEqualTo(1);

        assertThatThrownBy(stream::next).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void reconnectThatFailsWithAnIoErrorCountsAsOneAttemptAndIsRetried() throws Exception {
        SseEventStream stream = new SseEventStream(connectorsInTurn(lastEventId -> droppedAfter("data: 1\n\n"),
                lastEventId -> {
                    throw new IOException("refused");
                }, lastEventId -> new CompleteBody("data: 2\n\n")), codec, null, true, 1, waits::add,
                SseEventStream.NO_TOTAL_LIMIT);

        assertThat(drain(stream)).containsExactly(1, 2);
        assertThat(waits).hasSize(2);
    }

    @Test
    void reconnectThatGetsAnErrorStatusCountsAsOneAttemptAndIsRetried() throws Exception {
        SseEventStream stream = new SseEventStream(connectorsInTurn(lastEventId -> droppedAfter("data: 1\n\n"),
                lastEventId -> {
                    throw new SseEventStream.HandshakeStatusException(new UtcpException("status 503"));
                }, lastEventId -> new CompleteBody("data: 2\n\n")), codec, null, true, 1, waits::add,
                SseEventStream.NO_TOTAL_LIMIT);

        assertThat(drain(stream)).containsExactly(1, 2);
        assertThat(waits).hasSize(2);
    }

    @Test
    void interruptedWaitBeforeAReconnectEndsTheStreamAndKeepsTheInterrupt() throws Exception {
        SseEventStream stream = new SseEventStream(connectionsInTurn(droppedAfter("data: 1\n\n")), codec, null, true,
                1, millis -> {
                    throw new InterruptedException("interrupted by the test");
                }, SseEventStream.NO_TOTAL_LIMIT);
        assertThat(stream.next()).isEqualTo(1);

        assertThatThrownBy(stream::hasNext).isInstanceOf(UtcpException.class).hasMessage(
                "SSE reconnect was interrupted");
        assertThat(Thread.interrupted()).isTrue();
        assertThat(stream.hasNext()).isFalse();
    }
}
