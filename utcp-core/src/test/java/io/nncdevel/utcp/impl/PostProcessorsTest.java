package io.nncdevel.utcp.impl;

import static io.nncdevel.utcp.testsupport.TestTools.tool;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.spi.ToolPostProcessor;
import io.nncdevel.utcp.testsupport.TestCallTemplate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class PostProcessorsTest {

    private static final UtcpRegistry REGISTRY = UtcpRegistry.of(new CorePlugin());
    private static final Tool TOOL = tool("weather.now");
    private static final CallTemplate MANUAL = TestCallTemplate.of("weather", "test", null);

    private static ToolPostProcessor processor(Map<String, Object> config) {
        return REGISTRY.createToolPostProcessor(config);
    }

    private static Object apply(ToolPostProcessor processor, Object result) {
        return processor.postProcess(null, TOOL, MANUAL, result);
    }

    private static Map<String, Object> filter(Object... keyValues) {
        Map<String, Object> config = new HashMap<>();
        config.put("tool_post_processor_type", "filter_dict");
        for (int i = 0; i < keyValues.length; i += 2) {
            config.put((String) keyValues[i], keyValues[i + 1]);
        }
        return config;
    }

    private static Map<String, Object> limit(Object... keyValues) {
        Map<String, Object> config = filter(keyValues);
        config.put("tool_post_processor_type", "limit_strings");
        return config;
    }

    @Nested
    class FilterDict {

        private final Map<String, Object> weather = Map.of("city", "Tokyo", "secret", "s", "main", Map.of("temp",
                20, "secret", "x"), "list", List.of(Map.of("secret", 1, "dt", 1), Map.of("dt", 2), "plain"));

        @Test
        void excludeKeysRemovesKeysAtEveryDepth() {
            Object result = apply(processor(filter("exclude_keys", List.of("secret"))), weather);

            assertThat(result).isEqualTo(Map.of("city", "Tokyo", "main", Map.of("temp", 20), "list", List.of(Map.of(
                    "dt", 1), Map.of("dt", 2), "plain")));
        }

        @Test
        void onlyIncludeKeysKeepsMatchingEntriesWithTheirValues() {
            Object result = apply(processor(filter("only_include_keys", List.of("city", "main"))), weather);

            assertThat(result).isEqualTo(Map.of("city", "Tokyo", "main", Map.of("temp", 20, "secret", "x")));
        }

        @Test
        void onlyIncludeKeysKeepsPathsToNestedMatches() {
            Object result = apply(processor(filter("only_include_keys", List.of("temp", "dt"))), weather);

            assertThat(result).isEqualTo(Map.of("main", Map.of("temp", 20), "list", List.of(Map.of("dt", 1), Map.of(
                    "dt", 2), "plain")));
        }

        @Test
        void onlyIncludeKeysDropsArrayElementsWithoutMatches() {
            List<Object> list = List.of(Map.of("a", 1), Map.of("b", 2), List.of(Map.of("a", 3)), List.of(Map.of("c",
                    4)), "scalar");

            Object result = apply(processor(filter("only_include_keys", List.of("a"))), list);

            assertThat(result).isEqualTo(List.of(Map.of("a", 1), List.of(Map.of("a", 3)), "scalar"));
        }

        @Test
        void onlyIncludeKeysOnAnObjectWithoutMatchesGivesAnEmptyObject() {
            assertThat(apply(processor(filter("only_include_keys", List.of("x"))), Map.of("a", 1))).isEqualTo(Map
                    .of());
        }

        @Test
        void excludeIsAppliedBeforeOnlyInclude() {
            Object result = apply(processor(filter("exclude_keys", List.of("secret"), "only_include_keys", List.of(
                    "main"))), weather);

            assertThat(result).isEqualTo(Map.of("main", Map.of("temp", 20)));
        }

        @Test
        void scalarsAndNullPassThrough() {
            ToolPostProcessor processor = processor(filter("exclude_keys", List.of("a"), "only_include_keys", List
                    .of("b")));

            assertThat(apply(processor, "text")).isEqualTo("text");
            assertThat(apply(processor, null)).isNull();
        }

        @Test
        void withoutKeyOptionsTheResultIsUnchanged() {
            assertThat(apply(processor(filter()), weather)).isSameAs(weather);
        }

        @Test
        void inputIsNotModifiedAndNullValuesSurvive() {
            Map<String, Object> input = new LinkedHashMap<>();
            input.put("keep", null);
            input.put("drop", 1);
            input.put("nested", new ArrayList<>(Arrays.asList(null, "x")));

            Object result = apply(processor(filter("exclude_keys", List.of("drop"))), input);

            assertThat(input).containsOnlyKeys("keep", "drop", "nested");
            assertThat(result).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP).containsOnlyKeys(
                    "keep", "nested").containsEntry("keep", null);
        }
    }

    @Nested
    class ToolAndManualFilters {

        private final Map<String, Object> input = Map.of("secret", 1);

        private Object filterSecretKeyWith(Object... options) {
            List<Object> all = new ArrayList<>(List.of(options));
            all.add("exclude_keys");
            all.add(List.of("secret"));
            return apply(processor(filter(all.toArray())), input);
        }

        @Test
        void excludedToolIsSkipped() {
            assertThat(filterSecretKeyWith("exclude_tools", List.of("weather.now"))).isSameAs(input);
            assertThat(filterSecretKeyWith("exclude_tools", List.of("other.tool"))).isEqualTo(Map.of());
        }

        @Test
        void onlyIncludedToolsAreProcessed() {
            assertThat(filterSecretKeyWith("only_include_tools", List.of("other.tool"))).isSameAs(input);
            assertThat(filterSecretKeyWith("only_include_tools", List.of("weather.now"))).isEqualTo(Map.of());
            assertThat(filterSecretKeyWith("only_include_tools", List.of())).as("empty list means all tools")
                    .isEqualTo(Map.of());
        }

        @Test
        void excludedManualIsSkipped() {
            assertThat(filterSecretKeyWith("exclude_manuals", List.of("weather"))).isSameAs(input);
            assertThat(filterSecretKeyWith("exclude_manuals", List.of("other"))).isEqualTo(Map.of());
        }

        @Test
        void onlyIncludedManualsAreProcessed() {
            assertThat(filterSecretKeyWith("only_include_manuals", List.of("other"))).isSameAs(input);
            assertThat(filterSecretKeyWith("only_include_manuals", List.of("weather"))).isEqualTo(Map.of());
        }
    }

    @Nested
    class LimitStrings {

        @Test
        void truncatesNestedStringsAndKeepsKeysAndOtherValues() {
            Map<String, Object> input = Map.of("long_key_name", "abcdefgh", "n", 12345678, "list", List.of("123456",
                    true, Map.of("x", "zzzzzz")));

            Object result = apply(processor(limit("limit", 3)), input);

            assertThat(result).isEqualTo(Map.of("long_key_name", "abc", "n", 12345678, "list", List.of("123", true,
                    Map.of("x", "zzz"))));
        }

        @Test
        void defaultLimitIsTenThousand() {
            Object result = apply(processor(limit()), "x".repeat(10_001));

            assertThat((String) result).hasSize(10_000);
        }

        @Test
        void stringsWithinTheLimitAreUnchanged() {
            assertThat(apply(processor(limit("limit", 5)), "abcde")).isEqualTo("abcde");
            assertThat(apply(processor(limit("limit", 0)), "abc")).isEqualTo("");
            assertThat(apply(processor(limit("limit", 1)), null)).isNull();
        }

        @Test
        void countsCodePointsSoSurrogatePairsAreNotSplit() {
            assertThat(apply(processor(limit("limit", 2)), "a😀b")).isEqualTo("a😀");
        }

        @Test
        void negativeLimitIsRejected() {
            assertThatThrownBy(() -> processor(limit("limit", -1))).isInstanceOf(
                    UtcpSerializerValidationException.class).hasMessage("post_processing.limit must not be negative");
        }

        @Test
        void toolFiltersApply() {
            assertThat(apply(processor(limit("limit", 1, "exclude_tools", List.of("weather.now"))), "abc"))
                    .isEqualTo("abc");
            assertThat(apply(processor(limit("limit", 1, "only_include_manuals", List.of("weather"))), "abc"))
                    .isEqualTo("a");
        }
    }
}
