package io.nncdevel.utcp.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;

class JacksonJsonCodecTest {

    private final JsonCodec codec = JacksonJsonCodec.create();

    /** A bean whose property cannot be read, so writing it fails. */
    public static final class FailingBean {

        /**
         * Fails because the value is empty.
         *
         * @return never
         */
        public String getValue() {
            if (value.isEmpty()) {
                throw new IllegalStateException("unreadable");
            }
            return value;
        }

        private final String value = "";
    }

    @Test
    void parsesJsonIntoPlainJavaValues() {
        Object value = codec.parseJson("{\"a\":[1,2.5,true,null,\"s\"],\"b\":{}}");

        assertThat(value).asInstanceOf(InstanceOfAssertFactories.MAP).containsEntry("b", Map.of());
        assertThat(((Map<?, ?>) value).get("a")).asInstanceOf(InstanceOfAssertFactories.LIST).containsExactly(1, 2.5,
                true, null, "s");
    }

    @Test
    void parseJsonObjectRejectsOtherTopLevelValues() {
        assertThat(codec.parseJsonObject("{\"k\":\"v\"}")).containsEntry("k", "v");
        assertThatThrownBy(() -> codec.parseJsonObject("[1]")).isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessage("The JSON document must be an object");
    }

    @Test
    void invalidJsonIsReported() {
        assertThatThrownBy(() -> codec.parseJson("{")).isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessageStartingWith("Invalid JSON");
    }

    @Test
    void parsesYamlAndJsonAsYaml() {
        assertThat(codec.parseYamlObject("a: 1\nb:\n  - x\n")).containsEntry("a", 1).containsEntry("b", List.of("x"));
        assertThat(codec.parseYaml("{\"a\": 1}")).isEqualTo(Map.of("a", 1));
        assertThatThrownBy(() -> codec.parseYamlObject("- 1")).hasMessage("The YAML document must be an object");
        assertThatThrownBy(() -> codec.parseYaml("a: [1")).isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessageStartingWith("Invalid YAML");
    }

    @Test
    void writesCompactAndPrettyJson() {
        assertThat(codec.writeJson(Map.of("a", List.of(1)))).isEqualTo("{\"a\":[1]}");
        assertThat(codec.writeJsonPretty(Map.of("a", 1))).contains("\n").contains("\"a\" : 1");
        assertThat(codec.writeJson(null)).isEqualTo("null");
    }

    @Test
    void valuesThatCannotBeWrittenAreReported() {
        Object opaque = new FailingBean();

        assertThatThrownBy(() -> codec.writeJson(opaque)).isInstanceOf(UtcpSerializerValidationException.class)
                .hasMessageStartingWith("Cannot write JSON");
        assertThatThrownBy(() -> codec.writeJsonPretty(opaque)).isInstanceOf(UtcpSerializerValidationException.class);
    }

    @Test
    void nestingDepthLimitAppliesToJsonAndYaml() {
        JsonCodec limited = JacksonJsonCodec.builder().maxNestingDepth(3).build();

        assertThat(limited.parseJson("[[[1]]]")).isNotNull();
        assertThatThrownBy(() -> limited.parseJson("[[[[1]]]]")).isInstanceOf(
                UtcpSerializerValidationException.class);
        assertThatThrownBy(() -> limited.parseYaml("[[[[1]]]]")).isInstanceOf(
                UtcpSerializerValidationException.class);
    }

    @Test
    void stringLengthLimitAppliesToJsonAndYaml() {
        JsonCodec limited = JacksonJsonCodec.builder().maxStringLength(5).build();

        assertThat(limited.parseJson("\"abcde\"")).isEqualTo("abcde");
        assertThatThrownBy(() -> limited.parseJson("\"abcdef\"")).isInstanceOf(
                UtcpSerializerValidationException.class);
        assertThatThrownBy(() -> limited.parseYaml("a: abcdefghij")).isInstanceOf(
                UtcpSerializerValidationException.class);
    }

    @Test
    void documentLengthLimitAppliesToJsonAndYaml() {
        JsonCodec limited = JacksonJsonCodec.builder().maxDocumentLength(20).build();
        String big = "{\"a\":\"" + "x".repeat(100) + "\"}";

        assertThat(limited.parseJson("{\"a\":1}")).isEqualTo(Map.of("a", 1));
        assertThatThrownBy(() -> limited.parseJson(big)).isInstanceOf(UtcpSerializerValidationException.class);
        assertThatThrownBy(() -> limited.parseYaml(big)).isInstanceOf(UtcpSerializerValidationException.class);
    }

    @Test
    void builderRejectsNonPositiveLimits() {
        JacksonJsonCodec.Builder builder = JacksonJsonCodec.builder();

        assertThatThrownBy(() -> builder.maxNestingDepth(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> builder.maxStringLength(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> builder.maxDocumentLength(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void jsonDocumentOfExactlyTheMaximumLengthIsRead() {
        JsonCodec limited = JacksonJsonCodec.builder().maxDocumentLength(20).build();

        assertThat(limited.parseJson("{\"a\":\"" + "x".repeat(12) + "\"}")).isEqualTo(Map.of("a", "x".repeat(12)));
    }

    @Test
    void jsonDocumentOneCharacterOverTheMaximumLengthIsRejected() {
        JsonCodec limited = JacksonJsonCodec.builder().maxDocumentLength(20).build();

        assertThatThrownBy(() -> limited.parseJson("{\"a\":\"" + "x".repeat(13) + "\"}")).isInstanceOf(
                UtcpSerializerValidationException.class);
    }

    @Test
    void yamlDocumentOfExactlyTheMaximumLengthIsRead() {
        JsonCodec limited = JacksonJsonCodec.builder().maxDocumentLength(20).build();

        assertThat(limited.parseYaml("a: " + "x".repeat(17))).isEqualTo(Map.of("a", "x".repeat(17)));
    }

    @Test
    void yamlDocumentOneCodePointOverTheMaximumLengthIsRejected() {
        JsonCodec limited = JacksonJsonCodec.builder().maxDocumentLength(20).build();

        assertThatThrownBy(() -> limited.parseYaml("a: " + "x".repeat(18))).isInstanceOf(
                UtcpSerializerValidationException.class);
    }

    @Test
    void yamlAliasBombStaysSmallBecauseAnAliasIsReadAsTheNameOfItsAnchor() {
        String bomb = """
                a: &a ["lol","lol","lol","lol","lol","lol","lol","lol","lol"]
                b: &b [*a,*a,*a,*a,*a,*a,*a,*a,*a]
                c: &c [*b,*b,*b,*b,*b,*b,*b,*b,*b]
                d: &d [*c,*c,*c,*c,*c,*c,*c,*c,*c]
                e: &e [*d,*d,*d,*d,*d,*d,*d,*d,*d]
                f: &f [*e,*e,*e,*e,*e,*e,*e,*e,*e]
                g: &g [*f,*f,*f,*f,*f,*f,*f,*f,*f]
                h: &h [*g,*g,*g,*g,*g,*g,*g,*g,*g]
                i: &i [*h,*h,*h,*h,*h,*h,*h,*h,*h]
                """;

        Map<String, Object> document = codec.parseYamlObject(bomb);

        assertThat(document).hasSize(9).containsEntry("b", List.of("a", "a", "a", "a", "a", "a", "a", "a", "a"))
                .containsEntry("i", List.of("h", "h", "h", "h", "h", "h", "h", "h", "h"));
    }
}
