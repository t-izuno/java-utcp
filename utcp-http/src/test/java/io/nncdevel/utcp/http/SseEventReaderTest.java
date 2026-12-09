package io.nncdevel.utcp.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.exception.UtcpException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class SseEventReaderTest {

    private static SseEventReader reader(String text) {
        return new SseEventReader(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), null);
    }

    @Test
    void fieldsFollowTheEventStreamInterpretationRules() throws IOException {
        try (SseEventReader reader = reader("id: a\0b\nretry: 12x\nretry: 250\nevent:custom\ndata:x\n\n")) {
            SseEventReader.SseEvent event = reader.next();

            assertThat(event).isEqualTo(new SseEventReader.SseEvent("custom", "x"));
            assertThat(reader.lastEventId()).isNull();
            assertThat(reader.retry()).isEqualTo(250L);
        }
    }

    @Test
    void eventsWithoutDataAreNotDispatchedButStillSetTheId() throws IOException {
        try (SseEventReader reader = reader("id: 7\nunknown: 1\n\nevent: e\n\ndata: d\n\n")) {
            assertThat(reader.next()).isEqualTo(new SseEventReader.SseEvent("message", "d"));
            assertThat(reader.lastEventId()).isEqualTo("7");
        }
    }

    @Test
    void emptyIdResetsTheLastEventId() throws IOException {
        try (SseEventReader reader = reader("id: 1\ndata: a\n\nid\ndata: b\n\n")) {
            reader.next();
            assertThat(reader.lastEventId()).isEqualTo("1");
            reader.next();
            assertThat(reader.lastEventId()).isEmpty();
        }
    }

    @Test
    void unterminatedEventAtTheEndIsDiscarded() throws IOException {
        try (SseEventReader reader = reader("data: complete\n\ndata: partial\n")) {
            assertThat(reader.next()).isEqualTo(new SseEventReader.SseEvent("message", "complete"));
            assertThat(reader.next()).isNull();
        }
    }

    @Test
    void retryWithoutDigitsOrWithASignIsIgnored() throws IOException {
        try (SseEventReader reader = reader("retry:\nretry: -5\nretry: +5\ndata: x\n\n")) {
            reader.next();
            assertThat(reader.retry()).isNull();
        }
    }

    @Test
    void emptyEventTypeIsTheDefaultMessageType() throws IOException {
        try (SseEventReader reader = reader("event:\ndata: x\n\n")) {
            assertThat(reader.next()).isEqualTo(new SseEventReader.SseEvent("message", "x"));
        }
    }

    @Test
    void retryTooLargeForALongIsIgnored() throws IOException {
        try (SseEventReader reader = reader("retry: 99999999999999999999\ndata: x\n\n")) {
            reader.next();
            assertThat(reader.retry()).isNull();
        }
    }

    @Test
    void lastEventIdIsCarriedOverFromThePreviousConnection() {
        SseEventReader reader = new SseEventReader(new ByteArrayInputStream(new byte[0]), "prev");

        assertThat(reader.lastEventId()).isEqualTo("prev");
    }

    @Test
    void eventOfExactlyTheLimitIsDispatched() throws IOException {
        // The limit counts the characters of the event's lines, field names included.
        String event = "data:" + "a".repeat(SseEventReader.MAX_EVENT_CHARS - 5) + "\n\n";

        try (SseEventReader reader = reader(event)) {
            assertThat(reader.next()).extracting(SseEventReader.SseEvent::data).asString().hasSize(16 * 1024 * 1024
                    - 5);
        }
    }

    @Test
    void eventOneCharacterOverTheLimitFailsTheStream() {
        String event = "data:" + "a".repeat(SseEventReader.MAX_EVENT_CHARS - 4) + "\n\n";

        assertThatThrownBy(() -> reader(event).next()).isInstanceOf(UtcpException.class).hasMessageContaining(
                "blank-line delimiter");
    }
}
