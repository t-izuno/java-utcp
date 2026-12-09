package io.nncdevel.utcp.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class VariableReferencesTest {

    /** The pattern the scanner replaces; the test keeps it as the reference for the expected behavior. */
    private static final Pattern VARIABLE = Pattern.compile("\\$\\{([a-zA-Z0-9_]+)\\}|\\$([a-zA-Z0-9_]+)");

    private static List<VariableReferences.Reference> byPattern(String text) {
        List<VariableReferences.Reference> references = new ArrayList<>();
        Matcher matcher = VARIABLE.matcher(text);
        while (matcher.find()) {
            String name = Objects.requireNonNullElseGet(matcher.group(1), () -> matcher.group(2));
            references.add(new VariableReferences.Reference(matcher.start(), matcher.end(), name));
        }
        return references;
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "$", "$$", "a", "$a", "${a}", "${", "${}", "${a", "${a-b}", "$-", "$a$b", "${a}${b}",
            "$a${b}", "${a}b", "$$a", "$${a}", "x$A_1.y", "${A_1}}", "{a}", "$ä", "${ä}", "$aä", "a$", "${a}$", "$_",
            "${_}", "$9", "$ {a}", "${ a}", "$a}", "${{a}}", "prefix ${HOST}:${PORT}/path"})
    void findsWhatTheReplacedPatternFound(String text) {
        assertThat(VariableReferences.find(text)).isEqualTo(byPattern(text));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"a|true", "z|true", "A|true", "Z|true", "0|true", "9|true", "_|true",
            "-|false", "{|false", "}|false", "`|false", "@|false", "[|false", "/|false", ":|false", "ä|false",
            "١|false", "' '|false"})
    void acceptsOnlyAsciiLettersDigitsAndUnderscoreInNames(char c, boolean expected) {
        assertThat(VariableReferences.isNameCharacter(c)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"$ref|true", "{\"$ref\": \"#/a\"}|true", "$ref/x|true",
            "$refresh_token|false", "${refresh}|false", "$ref1|false", "$ref_|false", "$refA $ref|true", "''|false",
            "$re|false", "$refä|true", "x$ref|true"})
    void treatsRefAsAKeywordOnlyWithoutAFollowingNameCharacter(String text, boolean expected) {
        assertThat(DefaultVariableSubstitutor.isSchemaReference(text)).isEqualTo(expected);
    }
}
