package io.nncdevel.utcp.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Checks the hand-written scanners of the CLI protocol against the regular expressions they replace, which stay here as
 * the reference for the expected behavior.
 */
class TextScanningTest {

    private static final Pattern PLACEHOLDER = Pattern.compile("UTCP_ARG_([a-zA-Z0-9_]+?)_UTCP_END");

    private static final Pattern TRAILING_LINE_BREAKS = Pattern.compile("[\\r\\n]+$");

    private static final String START = "UTCP_ARG_";

    private static final String END = "_UTCP_END";

    private static final char[] LINE_BREAK_ALPHABET = {'a', '\r', '\n', (char) 0x85, (char) 0x2028, (char) 0x2029};

    private static ArgumentBindings.@Nullable Placeholder byPattern(String command, int start) {
        Matcher matcher = PLACEHOLDER.matcher(command).region(start, command.length());
        if (!matcher.lookingAt()) {
            return null;
        }
        return new ArgumentBindings.Placeholder(matcher.group(), matcher.group(1), matcher.end());
    }

    private static void addStrings(StringBuilder prefix, int remaining, List<String> out) {
        out.add(prefix.toString());
        if (remaining == 0) {
            return;
        }
        for (char c : LINE_BREAK_ALPHABET) {
            prefix.append(c);
            addStrings(prefix, remaining - 1, out);
            prefix.setLength(prefix.length() - 1);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "U", START, START + END, START + "a" + END, START + "_" + END, START + "__" + END,
            START + "a_" + END, START + "a" + END + END, START + "a" + END + START + "b" + END,
            START + "a" + START + "b"
                    + END,
            START + "a-b" + END, START + "ä" + END, START + "a" + "_UTCP_EN", START + "a", "x" + START + "a" + END,
            START + START + "a" + END, START + "a_UTCP_ENDx_UTCP_END", START + "A9z" + END, START + "a b" + END,
            START + "a\n" + END, "utcp_arg_a_utcp_end"})
    void placeholdersAreReadLikeTheReplacedPatternAtEveryIndex(String command) {
        for (int i = 0; i <= command.length(); i++) {
            assertThat(ArgumentBindings.placeholderAt(command, i)).as("index %d", i).isEqualTo(byPattern(command, i));
        }
    }

    @Test
    void trailingLineBreaksAreRemovedLikeTheReplacedPatternForAllShortTexts() {
        List<String> texts = new ArrayList<>();
        addStrings(new StringBuilder(), 5, texts);

        List<String> mismatches = texts.stream().filter(t -> !CliCommunicationProtocol.withoutTrailingLineBreaks(t)
                .equals(TRAILING_LINE_BREAKS.matcher(t).replaceFirst(""))).toList();

        assertThat(texts).hasSizeGreaterThan(9000);
        assertThat(mismatches).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a", "a\n", "a\r\n", "a\n\n", "\n", "\r\n\r\n", "a\nb", "a\n\u0085", "\u0085",
            "a \n"})
    void trailingLineBreaksAreRemovedLikeTheReplacedPattern(String text) {
        assertThat(CliCommunicationProtocol.withoutTrailingLineBreaks(text)).isEqualTo(TRAILING_LINE_BREAKS.matcher(
                text).replaceFirst(""));
    }
}
