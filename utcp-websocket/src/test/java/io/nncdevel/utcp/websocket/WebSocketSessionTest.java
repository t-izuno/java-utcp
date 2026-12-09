package io.nncdevel.utcp.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.websocket.WebSocketSession.BinaryMessage;
import io.nncdevel.utcp.websocket.WebSocketSession.Closed;
import io.nncdevel.utcp.websocket.WebSocketSession.Event;
import io.nncdevel.utcp.websocket.WebSocketSession.Failed;
import io.nncdevel.utcp.websocket.WebSocketSession.TextMessage;
import java.io.IOException;
import java.net.URI;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** Drives the listener side of a session the way the JDK does, one event at a time, without a network. */
class WebSocketSessionTest {

    private static final int LIMIT = 16 * 1024 * 1024;

    private static final Duration WAIT = Duration.ofSeconds(1);

    private final RecordingWebSocket socket = new RecordingWebSocket();

    private final WebSocketSession session = openSession(socket);

    private static WebSocketSession openSession(RecordingWebSocket socket) {
        WebSocketSession session = new WebSocketSession();
        session.onOpen(socket);
        session.opened(socket, URI.create("ws://127.0.0.1:1/"));
        return session;
    }

    @Test
    void onOpen_requestsOneMessage() {
        assertThat(socket.requested.get()).isEqualTo(1);
    }

    @Test
    void completeMessage_isQueuedWithoutRequestingTheNextOne() {
        session.onText(socket, "first", true);

        assertThat(socket.requested.get()).isEqualTo(1);
    }

    @Test
    void nextEvent_afterTakingAMessage_requestsTheNextOne() throws InterruptedException {
        session.onText(socket, "first", true);

        Event event = session.nextEvent(WAIT);

        assertThat(event).isEqualTo(new TextMessage("first"));
        assertThat(socket.requested.get()).isEqualTo(2);
    }

    @Test
    void fragment_requestsTheRestOfItsMessage() throws InterruptedException {
        session.onText(socket, "hel", false);
        session.onText(socket, "lo", true);

        assertThat(socket.requested.get()).isEqualTo(2);
        assertThat(session.nextEvent(WAIT)).isEqualTo(new TextMessage("hello"));
    }

    @Test
    void discardPendingMessages_dropsTheQueuedMessageAndRequestsAReplacement() {
        session.onText(socket, "unsolicited", true);

        session.discardPendingMessages();

        assertThat(socket.requested.get()).isEqualTo(2);
    }

    @Test
    void discardPendingMessages_withNothingQueued_requestsNothing() {
        session.discardPendingMessages();

        assertThat(socket.requested.get()).isEqualTo(1);
    }

    @Test
    void textMessageOfExactlyTheLimit_isQueued() throws InterruptedException {
        session.onText(socket, CharBuffer.wrap(new char[LIMIT - 1]), false);
        session.onText(socket, "x", true);

        assertThat(session.nextEvent(WAIT)).isInstanceOf(TextMessage.class);
        assertThat(socket.aborted).isFalse();
    }

    @Test
    void textMessageOneCharacterOverTheLimit_failsAndAbortsTheConnection() throws InterruptedException {
        session.onText(socket, CharBuffer.wrap(new char[LIMIT]), false);
        session.onText(socket, "x", true);

        assertThat(session.nextEvent(WAIT)).isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.error())
                .isInstanceOf(UtcpException.class).hasMessage("The WebSocket message is longer than 16777216"
                        + " characters"));
        assertThat(socket.aborted).isTrue();
    }

    @Test
    void binaryMessageOfExactlyTheLimit_isQueued() throws InterruptedException {
        session.onBinary(socket, ByteBuffer.allocate(LIMIT), true);

        assertThat(session.nextEvent(WAIT)).isInstanceOfSatisfying(BinaryMessage.class,
                message -> assertThat(message.bytes()).hasSize(LIMIT));
        assertThat(socket.aborted).isFalse();
    }

    @Test
    void binaryMessageOneByteOverTheLimit_failsAndAbortsTheConnection() throws InterruptedException {
        session.onBinary(socket, ByteBuffer.allocate(LIMIT), false);
        session.onBinary(socket, ByteBuffer.allocate(1), true);

        assertThat(session.nextEvent(WAIT)).isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.error())
                .hasMessage("The WebSocket message is longer than 16777216 bytes"));
        assertThat(socket.aborted).isTrue();
    }

    @Test
    void secondEndOfTheConnection_isNotQueued() throws InterruptedException {
        session.onClose(socket, 1000, "bye");
        session.onError(socket, new IllegalStateException("late"));

        assertThat(session.nextEvent(WAIT)).isEqualTo(new Closed(1000, "bye"));
        assertThat(session.isUsable()).isFalse();
    }

    @Test
    void abandon_beforeTheHandshakeCompletes_abortsTheConnectionWhenItOpens() {
        WebSocketSession abandoned = new WebSocketSession();
        RecordingWebSocket late = new RecordingWebSocket();

        abandoned.abandon();
        abandoned.onOpen(late);

        assertThat(late.aborted).isTrue();
        assertThat(late.requested.get()).isZero();
    }

    @Test
    void abandon_afterTheConnectionOpened_abortsIt() {
        session.abandon();

        assertThat(socket.aborted).isTrue();
    }

    @Test
    void isUsable_whileOpen_isTrue() {
        assertThat(session.isUsable()).isTrue();
    }

    @Test
    void isUsable_afterTheConnectionWasAborted_isFalse() {
        session.abandon();

        assertThat(session.isUsable()).isFalse();
    }

    @Test
    void isUsable_whenOnlyTheInputIsClosed_isFalse() {
        socket.inputClosed = true;

        assertThat(session.isUsable()).isFalse();
    }

    @Test
    void sendText_whenTheSendFails_throwsWithTheCause() {
        IOException failure = new IOException("output closed");
        socket.sendTextResult = CompletableFuture.failedFuture(failure);

        assertThatThrownBy(() -> session.sendText("m", WAIT)).isInstanceOf(UtcpException.class)
                .hasMessage("Could not send the WebSocket message").hasCause(failure);
    }

    @Test
    void close_whenInterruptedWhileTheCloseFrameIsSent_keepsTheInterruptAndAbortsTheConnection() {
        socket.sendCloseResult = new CompletableFuture<>();
        Thread.currentThread().interrupt();

        session.close();

        assertThat(Thread.interrupted()).isTrue();
        assertThat(socket.aborted).isTrue();
        assertThat(session.isUsable()).isFalse();
    }

    /**
     * Records the demand and whether the connection was aborted; the results of sending a text message and a close
     * frame can be replaced by a test.
     */
    private static final class RecordingWebSocket implements WebSocket {

        private final AtomicLong requested = new AtomicLong();

        private boolean aborted;

        private boolean inputClosed;

        private CompletableFuture<WebSocket> sendTextResult = CompletableFuture.completedFuture(this);

        private CompletableFuture<WebSocket> sendCloseResult = CompletableFuture.completedFuture(this);

        @Override
        public CompletableFuture<WebSocket> sendText(CharSequence data, boolean last) {
            return sendTextResult;
        }

        @Override
        public CompletableFuture<WebSocket> sendBinary(ByteBuffer data, boolean last) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<WebSocket> sendPing(ByteBuffer message) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<WebSocket> sendPong(ByteBuffer message) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<WebSocket> sendClose(int statusCode, String reason) {
            return sendCloseResult;
        }

        @Override
        public void request(long n) {
            requested.addAndGet(n);
        }

        @Override
        public String getSubprotocol() {
            return "";
        }

        @Override
        public boolean isOutputClosed() {
            return aborted;
        }

        @Override
        public boolean isInputClosed() {
            return aborted || inputClosed;
        }

        @Override
        public void abort() {
            aborted = true;
        }
    }
}
