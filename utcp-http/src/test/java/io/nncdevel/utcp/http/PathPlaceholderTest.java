package io.nncdevel.utcp.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class PathPlaceholderTest {

    /** The pattern the scanner replaces; kept here as the reference for its behavior. */
    private static final Pattern REFERENCE = Pattern.compile("\\{([^{}]+)\\}");

    @ParameterizedTest(name = "[{index}] ''{0}'' -> ''{1}''")
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
            "\"\"|\"\"",
            "{|{",
            "}|}",
            "{}|{}",
            "{a}|<a>",
            "/x/{id}|/x/<id>",
            "{a}{b}|<a><b>",
            "{{a}}|{<a>}",
            "{a{b}|{a<b>",
            "{a|{a",
            "a}|a}",
            "{}{a}|{}<a>",
            "/{a}/|/<a>/",
            "\"{ }\"|\"< >\"",
            "/{名前}/{ä}|/<名前>/<ä>",
            "{a}}{|<a>}{",
    })
    void replacePathPlaceholders_replacesNamesBetweenBraces(String template, String expected) {
        String replaced = RequestFactory.replacePathPlaceholders(template, name -> "<" + name + ">");

        assertThat(replaced).isEqualTo(expected).isEqualTo(reference(template));
    }

    @ParameterizedTest
    @ValueSource(strings = {"a\nb", "{a\nb}", "{a\r}\n{", "x{\t}y", "{\u00e4\u0301}"})
    void replacePathPlaceholders_treatsLineBreaksAsNameCharacters(String template) {
        assertThat(RequestFactory.replacePathPlaceholders(template, name -> "<" + name + ">"))
                .isEqualTo(reference(template));
    }

    private static String reference(String template) {
        return REFERENCE.matcher(template).replaceAll(m -> Matcher.quoteReplacement("<" + m.group(1) + ">"));
    }
}
