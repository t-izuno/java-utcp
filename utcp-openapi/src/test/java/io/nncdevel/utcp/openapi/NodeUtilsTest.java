package io.nncdevel.utcp.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NodeUtilsTest {

    @Test
    void nonEmptyStringReturnsAText() {
        assertThat(NodeUtils.nonEmptyString("a")).isEqualTo("a");
    }

    @Test
    void nonEmptyStringOfAnEmptyTextIsNull() {
        assertThat(NodeUtils.nonEmptyString("")).isNull();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 5})
    void nonEmptyStringOfANumberIsNull(int number) {
        assertThat(NodeUtils.nonEmptyString(number)).isNull();
    }

    @Test
    void stringsSkipsElementsThatAreNotStrings() {
        assertThat(NodeUtils.strings(Arrays.asList("a", 1, null, "b"))).containsExactly("a", "b");
    }

    @Test
    void copyLeavesOutNullValues() {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("kept", 1);
        node.put("dropped", null);

        assertThat(NodeUtils.copy(node)).containsExactly(Map.entry("kept", 1));
    }
}
