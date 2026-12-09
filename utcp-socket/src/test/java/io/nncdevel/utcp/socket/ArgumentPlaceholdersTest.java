package io.nncdevel.utcp.socket;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ArgumentPlaceholdersTest {

    static Stream<Arguments> names() {
        return Stream.of(
                Arguments.of("", List.of()),
                Arguments.of("x", List.of()),
                Arguments.of("UTCP_ARG_", List.of()),
                Arguments.of("UTCP_ARG_x", List.of()),
                Arguments.of("UTCP_ARG__UTCP_ARG", List.of()),
                Arguments.of("UTCP_ARG_x_UTCP_AR", List.of()),
                Arguments.of("UTCP_ARG_x_UTCP_ARG", List.of("x")),
                Arguments.of("UTCP_ARG___UTCP_ARG", List.of("_")),
                Arguments.of("a UTCP_ARG_name_UTCP_ARG b", List.of("name")),
                Arguments.of("UTCP_ARG_a_UTCP_ARG" + "UTCP_ARG_b_UTCP_ARG", List.of("a", "b")),
                Arguments.of("UTCP_ARG_a_UTCP_ARG_b_UTCP_ARG", List.of("a")),
                Arguments.of("UTCP_ARG_UTCP_ARG_x_UTCP_ARG", List.of("UTCP_ARG_x")),
                Arguments.of("UTCP_ARG_a_b_UTCP_ARG", List.of("a_b")),
                Arguments.of("UTCP_ARG_名前_UTCP_ARG", List.of("名前")),
                Arguments.of("UTCP_ARG_a\nb_UTCP_ARG", List.of()),
                Arguments.of("UTCP_ARG_a\rb_UTCP_ARG", List.of()),
                Arguments.of("UTCP_ARG_a" + (char) 0x0085 + "b_UTCP_ARG", List.of()),
                Arguments.of("UTCP_ARG_a" + (char) 0x2028 + "b_UTCP_ARG", List.of()),
                Arguments.of("UTCP_ARG_a" + (char) 0x2029 + "b_UTCP_ARG", List.of()),
                Arguments.of("UTCP_ARG_a\tb_UTCP_ARG", List.of("a\tb")),
                Arguments.of("UTCP_ARG_\nUTCP_ARG_x_UTCP_ARG", List.of("x")),
                Arguments.of("UTCP_ARG_UTCP_ARG_\n_UTCP_ARG", List.of()));
    }

    @ParameterizedTest
    @MethodSource("names")
    void findsPlaceholdersLikeTheLazyPatternWithoutLineTerminators(String text, List<String> expected) {
        List<String> found = new ArrayList<>();
        ArgumentPlaceholders.Placeholder placeholder = ArgumentPlaceholders.find(text, 0);
        while (placeholder != null) {
            found.add(placeholder.name());
            assertThat(text.substring(placeholder.start(), placeholder.end()))
                    .isEqualTo("UTCP_ARG_" + placeholder.name() + "_UTCP_ARG");
            placeholder = ArgumentPlaceholders.find(text, placeholder.end());
        }
        assertThat(found).isEqualTo(expected);
    }

    static Stream<Arguments> replacements() {
        return Stream.of(
                Arguments.of("", ""),
                Arguments.of("plain", "plain"),
                Arguments.of("UTCP_ARG_a_UTCP_ARG", "A"),
                Arguments.of("<UTCP_ARG_a_UTCP_ARG>", "<A>"),
                Arguments.of("UTCP_ARG_a_UTCP_ARG" + "UTCP_ARG_b_UTCP_ARG", "AB"),
                Arguments.of("UTCP_ARG_keep_UTCP_ARG", "UTCP_ARG_keep_UTCP_ARG"),
                Arguments.of("x UTCP_ARG_keep_UTCP_ARG UTCP_ARG_a_UTCP_ARG", "x UTCP_ARG_keep_UTCP_ARG A"),
                Arguments.of("UTCP_ARG_a", "UTCP_ARG_a"),
                Arguments.of("$1 \\ UTCP_ARG_a_UTCP_ARG", "$1 \\ A"));
    }

    @ParameterizedTest
    @MethodSource("replacements")
    void replacesKnownNamesAndKeepsUnknownOnes(String text, String expected) {
        assertThat(ArgumentPlaceholders.replace(text, name -> name.equals("keep")
                ? null
                : name.toUpperCase(Locale.ROOT))).isEqualTo(expected);
    }

    @Test
    void doesNotScanReplacementTextAgain() {
        assertThat(ArgumentPlaceholders.replace("UTCP_ARG_a_UTCP_ARG", name -> "UTCP_ARG_a_UTCP_ARG$"))
                .isEqualTo("UTCP_ARG_a_UTCP_ARG$");
    }
}
