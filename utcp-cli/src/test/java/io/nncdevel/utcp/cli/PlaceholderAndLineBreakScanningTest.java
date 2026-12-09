package io.nncdevel.utcp.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Checks the hand-written scanners for placeholders ({@link ArgumentBindings#placeholderAt}) and trailing line breaks
 * ({@link CliCommunicationProtocol#withoutTrailingLineBreaks}) against the regular expressions they replace, which stay
 * here as the reference for the expected behavior.
 */
class PlaceholderAndLineBreakScanningTest {

    private static final Pattern PLACEHOLDER = Pattern.compile("UTCP_ARG_([a-zA-Z0-9_]+?)_UTCP_END");

    private static final Pattern TRAILING_LINE_BREAKS = Pattern.compile("[\\r\\n]+$");

    private static final String START = "UTCP_ARG_";

    private static final String END = "_UTCP_END";

    private static final char[] LINE_BREAK_ALPHABET = {'a', '\r', '\n', (char) 0x85, (char) 0x2028, (char) 0x2029};

    private static final int MAX_GENERATED_LENGTH = 5;

    private static ArgumentBindings.@Nullable Placeholder byPattern(String command, int start) {
        Matcher matcher = PLACEHOLDER.matcher(command).region(start, command.length());
        if (!matcher.lookingAt()) {
            return null;
        }
        return new ArgumentBindings.Placeholder(matcher.group(), matcher.group(1), matcher.end());
    }

    /** Every command below at every index from 0 to its length. */
    static Stream<Arguments> commandsAtEveryIndex() {
        return Stream.of("", "U", START, START + END, START + "a" + END, START + "_" + END, START + "__" + END,
                START + "a_" + END, START + "a" + END + END, START + "a" + END + START + "b" + END,
                START + "a" + START + "b" + END, START + "a-b" + END, START + "ä" + END, START + "a" + "_UTCP_EN",
                START + "a", "x" + START + "a" + END, START + START + "a" + END, START + "a_UTCP_ENDx_UTCP_END",
                START + "A9z" + END, START + "a b" + END, START + "a\n" + END, "utcp_arg_a_utcp_end")
                .flatMap(command -> IntStream.rangeClosed(0, command.length())
                        .mapToObj(index -> Arguments.of(command, index)));
    }

    /** Every text of up to {@value #MAX_GENERATED_LENGTH} characters over {@link #LINE_BREAK_ALPHABET}. */
    static Stream<String> allShortTexts() {
        List<String> texts = new ArrayList<>();
        addTexts(new StringBuilder(), MAX_GENERATED_LENGTH, texts);
        return texts.stream();
    }

    private static void addTexts(StringBuilder prefix, int remaining, List<String> out) {
        out.add(prefix.toString());
        if (remaining == 0) {
            return;
        }
        for (char c : LINE_BREAK_ALPHABET) {
            prefix.append(c);
            addTexts(prefix, remaining - 1, out);
            prefix.setLength(prefix.length() - 1);
        }
    }

    @ParameterizedTest
    @MethodSource("commandsAtEveryIndex")
    void placeholderIsReadLikeTheReplacedPattern(String command, int index) {
        assertThat(ArgumentBindings.placeholderAt(command, index)).isEqualTo(byPattern(command, index));
    }

    @Test
    void placeholderAtTheIndexIsReadWithItsNameAndEnd() {
        assertThat(ArgumentBindings.placeholderAt("echo UTCP_ARG_a_b_UTCP_END!", 5))
                .isEqualTo(new ArgumentBindings.Placeholder("UTCP_ARG_a_b_UTCP_END", "a_b", 26));
    }

    @Test
    void placeholderNameEndsAtTheFirstEndMarker() {
        assertThat(ArgumentBindings.placeholderAt("UTCP_ARG_a_UTCP_END_UTCP_END", 0))
                .isEqualTo(new ArgumentBindings.Placeholder("UTCP_ARG_a_UTCP_END", "a", 19));
    }

    @Test
    void placeholderIsNotReadFromInsideIt() {
        assertThat(ArgumentBindings.placeholderAt("UTCP_ARG_a_UTCP_END", 1)).isNull();
    }

    @Test
    void placeholderWithoutEndMarkerIsNotRead() {
        assertThat(ArgumentBindings.placeholderAt("UTCP_ARG_a", 0)).isNull();
    }

    @ParameterizedTest
    @MethodSource("allShortTexts")
    void trailingLineBreaksAreRemovedLikeTheReplacedPatternForAllShortTexts(String text) {
        assertThat(CliCommunicationProtocol.withoutTrailingLineBreaks(text))
                .isEqualTo(TRAILING_LINE_BREAKS.matcher(text).replaceFirst(""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a", "a\n", "a\r\n", "a\n\n", "\n", "\r\n\r\n", "a\nb", "a\n\u0085", "\u0085",
            "a \n"})
    void trailingLineBreaksAreRemovedLikeTheReplacedPattern(String text) {
        assertThat(CliCommunicationProtocol.withoutTrailingLineBreaks(text)).isEqualTo(TRAILING_LINE_BREAKS.matcher(
                text).replaceFirst(""));
    }

    @Test
    void trailingCrLfRunIsRemoved() {
        assertThat(CliCommunicationProtocol.withoutTrailingLineBreaks("a\r\n\r\n")).isEqualTo("a");
    }

    @Test
    void crLfRunBeforeAFinalNextLineIsRemovedAndTheNextLineKept() {
        assertThat(CliCommunicationProtocol.withoutTrailingLineBreaks("a\r\n\u0085")).isEqualTo("a\u0085");
    }

    @Test
    void lineBreakInsideTheTextIsKept() {
        assertThat(CliCommunicationProtocol.withoutTrailingLineBreaks("a\nb\n")).isEqualTo("a\nb");
    }
}
