package io.nncdevel.utcp.socket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.exception.UtcpException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class TcpFramingTest {

    private static TcpCallTemplate template(FramingStrategy framing, int prefixBytes, ByteOrder order,
            String delimiter, boolean interpret, @Nullable Integer fixedLength, int maxResponseSize) {
        return new TcpCallTemplate("t", "127.0.0.1", 9000, RequestDataFormat.JSON, null, "utf-8", framing,
                prefixBytes, order, delimiter, interpret, fixedLength, maxResponseSize, 1000, null);
    }

    private static TcpCallTemplate lengthPrefix(int bytes, ByteOrder order) {
        return template(FramingStrategy.LENGTH_PREFIX, bytes, order, "\0", true, null, 1024);
    }

    private static TcpCallTemplate delimited(String delimiter, boolean interpret, int max) {
        return template(FramingStrategy.DELIMITER, 4, ByteOrder.BIG_ENDIAN, delimiter, interpret, null, max);
    }

    private static byte[] bytes(int... values) {
        byte[] result = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = (byte) values[i];
        }
        return result;
    }

    private static ByteArrayInputStream input(byte[] bytes) {
        return new ByteArrayInputStream(bytes);
    }

    @Test
    void encode_withLengthPrefix_writesTheLengthInTheConfiguredSizeAndOrder() {
        byte[] message = "abc".getBytes(StandardCharsets.UTF_8);

        assertThat(TcpFraming.encode(message, lengthPrefix(1, ByteOrder.BIG_ENDIAN)))
                .containsExactly(bytes(3, 'a', 'b', 'c'));
        assertThat(TcpFraming.encode(message, lengthPrefix(2, ByteOrder.LITTLE_ENDIAN)))
                .containsExactly(bytes(3, 0, 'a', 'b', 'c'));
        assertThat(TcpFraming.encode(message, lengthPrefix(4, ByteOrder.BIG_ENDIAN)))
                .containsExactly(bytes(0, 0, 0, 3, 'a', 'b', 'c'));
        assertThat(TcpFraming.encode(message, lengthPrefix(8, ByteOrder.LITTLE_ENDIAN)))
                .containsExactly(bytes(3, 0, 0, 0, 0, 0, 0, 0, 'a', 'b', 'c'));
    }

    @Test
    void encode_withRequestTooLongForTheLengthPrefix_fails() {
        assertThatThrownBy(() -> TcpFraming.encode(new byte[256], lengthPrefix(1, ByteOrder.BIG_ENDIAN)))
                .isInstanceOf(UtcpException.class).hasMessageContaining("1-byte length prefix");
        assertThat(TcpFraming.encode(new byte[255], lengthPrefix(1, ByteOrder.BIG_ENDIAN))).hasSize(256);
    }

    @Test
    void encode_withDelimiter_appendsTheInterpretedDelimiter() {
        assertThat(TcpFraming.encode(bytes('a'), delimited("\\r\\n", true, 10))).containsExactly(bytes('a', 13, 10));
        assertThat(TcpFraming.encode(bytes('a'), delimited("\\n", false, 10))).containsExactly(bytes('a', '\\', 'n'));
        assertThat(TcpFraming.encode(bytes('a'), delimited("\0", true, 10))).containsExactly(bytes('a', 0));
    }

    @Test
    void encode_withFixedLengthOrStream_sendsTheRequestUnframed() {
        byte[] message = bytes(1, 2, 3);

        assertThat(TcpFraming.encode(message, template(FramingStrategy.FIXED_LENGTH, 4, ByteOrder.BIG_ENDIAN, "\0",
                true, 5, 10))).containsExactly(message);
        assertThat(TcpFraming.encode(message, template(FramingStrategy.STREAM, 4, ByteOrder.BIG_ENDIAN, "\0", true,
                null, 10))).containsExactly(message);
    }

    @Test
    void read_withLengthPrefix_readsExactlyTheAnnouncedBytes() throws IOException {
        assertThat(TcpFraming.read(input(bytes(2, 'h', 'i', 'x')), lengthPrefix(1, ByteOrder.BIG_ENDIAN)))
                .containsExactly(bytes('h', 'i'));
        assertThat(TcpFraming.read(input(bytes(0, 2, 'h', 'i')), lengthPrefix(2, ByteOrder.BIG_ENDIAN)))
                .containsExactly(bytes('h', 'i'));
        assertThat(TcpFraming.read(input(bytes(2, 0, 0, 0, 'h', 'i')), lengthPrefix(4, ByteOrder.LITTLE_ENDIAN)))
                .containsExactly(bytes('h', 'i'));
        assertThat(TcpFraming.read(input(bytes(0, 0, 0, 0, 0, 0, 0, 2, 'h', 'i')), lengthPrefix(8,
                ByteOrder.BIG_ENDIAN))).containsExactly(bytes('h', 'i'));
        assertThatThrownBy(() -> TcpFraming.read(input(bytes(0xFF, 'x')), template(FramingStrategy.LENGTH_PREFIX, 1,
                ByteOrder.BIG_ENDIAN, "\0", true, null, 255))).hasMessageContaining("1 of 255 bytes");
    }

    @Test
    void read_withLengthPrefixAboveTheLimit_failsBeforeReadingTheBody() {
        assertThatThrownBy(() -> TcpFraming.read(input(bytes(0, 0, 4, 1)), lengthPrefix(4, ByteOrder.BIG_ENDIAN)))
                .isInstanceOf(UtcpException.class).hasMessageContaining("max_response_size");
        assertThatThrownBy(() -> TcpFraming.read(input(bytes(0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF)),
                lengthPrefix(8, ByteOrder.BIG_ENDIAN))).isInstanceOf(UtcpException.class);
    }

    @Test
    void read_withIncompleteLengthPrefixOrBody_fails() {
        assertThatThrownBy(() -> TcpFraming.read(input(bytes(0, 0)), lengthPrefix(4, ByteOrder.BIG_ENDIAN)))
                .isInstanceOf(UtcpException.class).hasMessageContaining("length prefix");
        assertThatThrownBy(() -> TcpFraming.read(input(bytes(5, 'a')), lengthPrefix(1, ByteOrder.BIG_ENDIAN)))
                .isInstanceOf(UtcpException.class).hasMessageContaining("1 of 5 bytes");
    }

    @Test
    void read_withDelimiter_returnsTheMessageWithoutTheDelimiter() throws IOException {
        assertThat(TcpFraming.read(input("hello\r\nrest".getBytes(StandardCharsets.UTF_8)), delimited("\\r\\n",
                true, 100))).containsExactly("hello".getBytes(StandardCharsets.UTF_8));
        assertThat(TcpFraming.read(input("a\rb\r\n".getBytes(StandardCharsets.UTF_8)), delimited("\r\n", false,
                100))).containsExactly("a\rb".getBytes(StandardCharsets.UTF_8));
        byte[] large = new byte[3000];
        Arrays.fill(large, 0, 2999, (byte) 'a');
        assertThat(TcpFraming.read(input(large), delimited("\0", true, 2999))).hasSize(2999);
    }

    @Test
    void read_withDelimiterMissingOrTooLate_fails() {
        assertThatThrownBy(() -> TcpFraming.read(input(bytes('a', 'b')), delimited("\0", true, 100)))
                .isInstanceOf(UtcpException.class).hasMessageContaining("before the message delimiter");
        assertThatThrownBy(() -> TcpFraming.read(input(bytes('a', 'b', 'c', 'd', 0)), delimited("\0", true, 3)))
                .isInstanceOf(UtcpException.class).hasMessageContaining("max_response_size");
    }

    @Test
    void read_withFixedLength_readsExactlyThatManyBytes() throws IOException {
        TcpCallTemplate fixed = template(FramingStrategy.FIXED_LENGTH, 4, ByteOrder.BIG_ENDIAN, "\0", true, 3, 10);

        assertThat(TcpFraming.read(input(bytes(1, 2, 3, 4)), fixed)).containsExactly(bytes(1, 2, 3));
        assertThatThrownBy(() -> TcpFraming.read(input(bytes(1, 2)), fixed)).isInstanceOf(UtcpException.class);
    }

    @Test
    void read_withStream_readsUntilTheEndAndEnforcesTheLimit() throws IOException {
        TcpCallTemplate stream = template(FramingStrategy.STREAM, 4, ByteOrder.BIG_ENDIAN, "\0", true, null, 3);

        assertThat(TcpFraming.read(input(bytes(1, 2, 3)), stream)).containsExactly(bytes(1, 2, 3));
        assertThatThrownBy(() -> TcpFraming.read(input(bytes(1, 2, 3, 4)), stream))
                .isInstanceOf(UtcpException.class).hasMessageContaining("max_response_size");
    }

    @Test
    void encode_withTwoByteLengthPrefix_acceptsTheLargestLengthAndRejectsOneMore() {
        assertThat(TcpFraming.encode(new byte[65_535], lengthPrefix(2, ByteOrder.BIG_ENDIAN))).hasSize(65_537);
        assertThatThrownBy(() -> TcpFraming.encode(new byte[65_536], lengthPrefix(2, ByteOrder.BIG_ENDIAN)))
                .isInstanceOf(UtcpException.class).hasMessageContaining("2-byte length prefix");
    }

    @Test
    void read_withLengthPrefixEqualToTheLimit_returnsTheMessage() throws IOException {
        TcpCallTemplate limitTwo = template(FramingStrategy.LENGTH_PREFIX, 1, ByteOrder.BIG_ENDIAN, "\0", true, null,
                2);

        assertThat(TcpFraming.read(input(bytes(2, 'h', 'i')), limitTwo)).containsExactly(bytes('h', 'i'));
    }

    @Test
    void read_withDelimitedMessageOfExactlyTheLimit_returnsTheMessage() throws IOException {
        assertThat(TcpFraming.read(input(bytes('a', 'b', 'c', '\r', '\n')), delimited("\r\n", false, 3)))
                .containsExactly(bytes('a', 'b', 'c'));
    }

    @Test
    void read_withDelimitedMessageOneByteOverTheLimit_fails() {
        assertThatThrownBy(() -> TcpFraming.read(input(bytes('a', 'b', 'c', 'd', '\r', '\n')), delimited("\r\n",
                false, 3))).isInstanceOf(UtcpException.class).hasMessageContaining("max_response_size");
    }

    @Test
    void read_withDelimiterAndTheLargestPossibleLimit_returnsTheMessage() throws IOException {
        assertThat(TcpFraming.read(input(bytes('o', 'k', 0)), delimited("\0", true, Integer.MAX_VALUE)))
                .containsExactly(bytes('o', 'k'));
    }

    @Test
    void read_withStreamAndTheLargestPossibleLimit_returnsEverythingUntilTheEnd() throws IOException {
        TcpCallTemplate stream = template(FramingStrategy.STREAM, 4, ByteOrder.BIG_ENDIAN, "\0", true, null,
                Integer.MAX_VALUE);

        assertThat(TcpFraming.read(input(bytes(1, 2, 3)), stream)).containsExactly(bytes(1, 2, 3));
    }

    @Test
    void interpretEscapes_handlesTheCommonEscapeSequences() {
        assertThat(TcpFraming.interpretEscapes("\\n\\r\\t\\\\\\'\\\"")).isEqualTo("\n\r\t\\'\"");
        assertThat(TcpFraming.interpretEscapes("\\a\\b\\f\\v")).isEqualTo("\u0007\b\f\u000B");
        assertThat(TcpFraming.interpretEscapes("\\x00\\x41\\0\\101\\1234")).isEqualTo("\0A\0AS4");
        assertThat(TcpFraming.interpretEscapes("\\u00e9\\U0001F600")).isEqualTo("é😀");
    }

    @Test
    void interpretEscapes_withOctalEscapeEndingTheText_decodesTheDigitsBeforeTheEnd() {
        assertThat(TcpFraming.interpretEscapes("\\7")).isEqualTo("\u0007");
        assertThat(TcpFraming.interpretEscapes("\\12")).isEqualTo("\n");
    }

    @Test
    void interpretEscapes_keepsUnknownOrIncompleteEscapesLiterally() {
        assertThat(TcpFraming.interpretEscapes("\\q")).isEqualTo("\\q");
        assertThat(TcpFraming.interpretEscapes("end\\")).isEqualTo("end\\");
        assertThat(TcpFraming.interpretEscapes("\\x4")).isEqualTo("\\x4");
        assertThat(TcpFraming.interpretEscapes("\\xZZ")).isEqualTo("\\xZZ");
        assertThat(TcpFraming.interpretEscapes("\\U00110000")).isEqualTo("\\U00110000");
        assertThat(TcpFraming.interpretEscapes("é")).isEqualTo("é");
    }
}
