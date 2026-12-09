package io.nncdevel.utcp.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LiteralFieldsTest {

    private static final List<String> PATHS = List.of("commands[].command", "script", "nested.inner");

    private static Map<String, Object> template() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("call_template_type", "x");
        map.put("commands", List.of(Map.of("command", "echo $A", "flag", "$B"), Map.of("command", "ls")));
        map.put("script", "$C");
        map.put("nested", Map.of("inner", "$D", "other", "$E"));
        map.put("url", "$F");
        return map;
    }

    @Test
    void removeDropsTheFieldsOnEveryPathAndKeepsTheRest() {
        Map<String, Object> removed = LiteralFields.remove(template(), PATHS);

        assertThat(removed).isEqualTo(Map.of("call_template_type", "x", "commands", List.of(Map.of("flag", "$B"),
                Map.of()), "nested", Map.of("other", "$E"), "url", "$F"));
    }

    @Test
    void removeDoesNotChangeTheInput() {
        Map<String, Object> original = template();
        LiteralFields.remove(original, PATHS);
        assertThat(original).isEqualTo(template());
    }

    @Test
    void restorePutsTheOriginalValuesBackIntoTheTransformedObject() {
        Map<String, Object> substituted = Map.of("call_template_type", "x", "commands", List.of(Map.of("flag",
                "b"), Map.of()), "nested", Map.of("other", "e"), "url", "f");

        Map<String, Object> restored = LiteralFields.restore(substituted, template(), PATHS);

        assertThat(restored).isEqualTo(Map.of("call_template_type", "x", "commands", List.of(Map.of("command",
                "echo $A", "flag", "b"), Map.of("command", "ls")), "script", "$C", "nested", Map.of("inner", "$D",
                        "other", "e"),
                "url", "f"));
    }

    @Test
    void pathsThatDoNotMatchTheShapeAreIgnored() {
        Map<String, Object> map = Map.of("commands", "not an array", "nested", "not an object", "a", List.of(1));
        List<String> paths = List.of("commands[].command", "nested.inner", "missing.deep", "a[].b", "a.b");

        assertThat(LiteralFields.remove(map, paths)).isEqualTo(map);
        assertThat(LiteralFields.restore(map, map, paths)).isEqualTo(map);
    }

    @Test
    void arrayPathAtTheEndRemovesTheWholeArray() {
        assertThat(LiteralFields.remove(Map.of("a", List.of(1), "b", 2), List.of("a[]"))).isEqualTo(Map.of("b", 2));
    }

    @Test
    void restoreRejectsArraysThatChangedLength() {
        Map<String, Object> original = template();
        Map<String, Object> shorter = Map.of("commands", List.of(Map.of()));

        assertThatThrownBy(() -> LiteralFields.restore(shorter, original, PATHS))
                .isInstanceOf(IllegalStateException.class);
    }
}
