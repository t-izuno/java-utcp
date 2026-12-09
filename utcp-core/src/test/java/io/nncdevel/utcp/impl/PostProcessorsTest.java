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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.InstanceOfAssertFactories;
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

    @Nested
    class FilterDict {

        private final Map<String, Object> weather = Map.of("city", "Tokyo", "secret", "s", "main", Map.of("temp",
                20, "secret", "x"), "list", List.of(Map.of("secret", 1, "dt", 1), Map.of("dt", 2), "plain"));

        @Test
        void excludeKeysRemovesKeysAtEveryDepth() {
            Object result = apply(
                    processor(Map.of("tool_post_processor_type", "filter_dict", "exclude_keys", List.of("secret"))),
                    weather);

            assertThat(result).isEqualTo(Map.of("city", "Tokyo", "main", Map.of("temp", 20), "list", List.of(Map.of(
                    "dt", 1), Map.of("dt", 2), "plain")));
        }

        @Test
        void onlyIncludeKeysKeepsMatchingEntriesWithTheirValues() {
            Object result = apply(processor(
                    Map.of("tool_post_processor_type", "filter_dict", "only_include_keys", List.of("city", "main"))),
                    weather);

            assertThat(result).isEqualTo(Map.of("city", "Tokyo", "main", Map.of("temp", 20, "secret", "x")));
        }

        @Test
        void onlyIncludeKeysKeepsPathsToNestedMatches() {
            Object result = apply(processor(
                    Map.of("tool_post_processor_type", "filter_dict", "only_include_keys", List.of("temp", "dt"))),
                    weather);

            assertThat(result).isEqualTo(Map.of("main", Map.of("temp", 20), "list", List.of(Map.of("dt", 1), Map.of(
                    "dt", 2), "plain")));
        }

        @Test
        void onlyIncludeKeysDropsArrayElementsWithoutMatches() {
            List<Object> list = List.of(Map.of("a", 1), Map.of("b", 2), List.of(Map.of("a", 3)), List.of(Map.of("c",
                    4)), "scalar");

            Object result = apply(
                    processor(Map.of("tool_post_processor_type", "filter_dict", "only_include_keys", List.of("a"))),
                    list);

            assertThat(result).isEqualTo(List.of(Map.of("a", 1), List.of(Map.of("a", 3)), "scalar"));
        }

        @Test
        void onlyIncludeKeysOnAnObjectWithoutMatchesGivesAnEmptyObject() {
            assertThat(apply(
                    processor(Map.of("tool_post_processor_type", "filter_dict", "only_include_keys", List.of("x"))),
                    Map.of("a", 1))).isEqualTo(Map
                            .of());
        }

        @Test
        void excludeIsAppliedBeforeOnlyInclude() {
            Object result = apply(processor(Map.of("tool_post_processor_type", "filter_dict", "exclude_keys",
                    List.of("secret"), "only_include_keys", List.of(
                            "main"))),
                    weather);

            assertThat(result).isEqualTo(Map.of("main", Map.of("temp", 20)));
        }

        @Test
        void scalarsAndNullPassThrough() {
            ToolPostProcessor processor = processor(Map.of("tool_post_processor_type", "filter_dict", "exclude_keys",
                    List.of("a"), "only_include_keys", List
                            .of("b")));

            assertThat(apply(processor, "text")).isEqualTo("text");
            assertThat(apply(processor, null)).isNull();
        }

        @Test
        void withoutKeyOptionsTheResultIsUnchanged() {
            assertThat(apply(processor(Map.of("tool_post_processor_type", "filter_dict")), weather)).isSameAs(weather);
        }

        @Test
        void inputIsNotModifiedAndNullValuesSurvive() {
            Map<String, Object> input = new LinkedHashMap<>();
            input.put("keep", null);
            input.put("drop", 1);
            input.put("nested", new ArrayList<>(Arrays.asList(null, "x")));

            Object result = apply(
                    processor(Map.of("tool_post_processor_type", "filter_dict", "exclude_keys", List.of("drop"))),
                    input);

            assertThat(input).containsOnlyKeys("keep", "drop", "nested");
            assertThat(result).asInstanceOf(InstanceOfAssertFactories.MAP).containsOnlyKeys(
                    "keep", "nested").containsEntry("keep", null);
        }
    }

    @Nested
    class ToolAndManualFilters {

        private final Map<String, Object> input = Map.of("secret", 1);

        @Test
        void excludedToolIsLeftUnprocessed() {
            ToolPostProcessor processor = processor(Map.of("tool_post_processor_type", "filter_dict", "exclude_keys",
                    List.of("secret"), "exclude_tools", List.of("weather.now")));

            assertThat(apply(processor, input)).isSameAs(input);
        }

        @Test
        void toolOutsideTheExcludedToolsIsProcessed() {
            ToolPostProcessor processor = processor(Map.of("tool_post_processor_type", "filter_dict", "exclude_keys",
                    List.of("secret"), "exclude_tools", List.of("other.tool")));

            assertThat(apply(processor, input)).isEqualTo(Map.of());
        }

        @Test
        void toolOutsideTheIncludedToolsIsLeftUnprocessed() {
            ToolPostProcessor processor = processor(Map.of("tool_post_processor_type", "filter_dict", "exclude_keys",
                    List.of("secret"), "only_include_tools", List.of("other.tool")));

            assertThat(apply(processor, input)).isSameAs(input);
        }

        @Test
        void includedToolIsProcessed() {
            ToolPostProcessor processor = processor(Map.of("tool_post_processor_type", "filter_dict", "exclude_keys",
                    List.of("secret"), "only_include_tools", List.of("weather.now")));

            assertThat(apply(processor, input)).isEqualTo(Map.of());
        }

        @Test
        void emptyIncludedToolsProcessEveryTool() {
            ToolPostProcessor processor = processor(Map.of("tool_post_processor_type", "filter_dict", "exclude_keys",
                    List.of("secret"), "only_include_tools", List.of()));

            assertThat(apply(processor, input)).isEqualTo(Map.of());
        }

        @Test
        void excludedManualIsLeftUnprocessed() {
            ToolPostProcessor processor = processor(Map.of("tool_post_processor_type", "filter_dict", "exclude_keys",
                    List.of("secret"), "exclude_manuals", List.of("weather")));

            assertThat(apply(processor, input)).isSameAs(input);
        }

        @Test
        void manualOutsideTheExcludedManualsIsProcessed() {
            ToolPostProcessor processor = processor(Map.of("tool_post_processor_type", "filter_dict", "exclude_keys",
                    List.of("secret"), "exclude_manuals", List.of("other")));

            assertThat(apply(processor, input)).isEqualTo(Map.of());
        }

        @Test
        void manualOutsideTheIncludedManualsIsLeftUnprocessed() {
            ToolPostProcessor processor = processor(Map.of("tool_post_processor_type", "filter_dict", "exclude_keys",
                    List.of("secret"), "only_include_manuals", List.of("other")));

            assertThat(apply(processor, input)).isSameAs(input);
        }

        @Test
        void includedManualIsProcessed() {
            ToolPostProcessor processor = processor(Map.of("tool_post_processor_type", "filter_dict", "exclude_keys",
                    List.of("secret"), "only_include_manuals", List.of("weather")));

            assertThat(apply(processor, input)).isEqualTo(Map.of());
        }
    }

    @Nested
    class LimitStrings {

        @Test
        void truncatesNestedStringsAndKeepsKeysAndOtherValues() {
            Map<String, Object> input = Map.of("long_key_name", "abcdefgh", "n", 12345678, "list", List.of("123456",
                    true, Map.of("x", "zzzzzz")));

            Object result = apply(processor(Map.of("tool_post_processor_type", "limit_strings", "limit", 3)), input);

            assertThat(result).isEqualTo(Map.of("long_key_name", "abc", "n", 12345678, "list", List.of("123", true,
                    Map.of("x", "zzz"))));
        }

        @Test
        void defaultLimitIsTenThousand() {
            Object result = apply(processor(Map.of("tool_post_processor_type", "limit_strings")), "x".repeat(10_001));

            assertThat((String) result).hasSize(10_000);
        }

        @Test
        void stringsWithinTheLimitAreUnchanged() {
            assertThat(apply(processor(Map.of("tool_post_processor_type", "limit_strings", "limit", 5)), "abcde"))
                    .isEqualTo("abcde");
            assertThat(apply(processor(Map.of("tool_post_processor_type", "limit_strings", "limit", 0)), "abc"))
                    .isEqualTo("");
            assertThat(apply(processor(Map.of("tool_post_processor_type", "limit_strings", "limit", 1)), null))
                    .isNull();
        }

        @Test
        void countsCodePointsSoSurrogatePairsAreNotSplit() {
            assertThat(apply(processor(Map.of("tool_post_processor_type", "limit_strings", "limit", 2)), "a😀b"))
                    .isEqualTo("a😀");
        }

        @Test
        void negativeLimitIsRejected() {
            assertThatThrownBy(() -> processor(Map.of("tool_post_processor_type", "limit_strings", "limit", -1)))
                    .isInstanceOf(
                            UtcpSerializerValidationException.class)
                    .hasMessage("post_processing.limit must not be negative");
        }

        @Test
        void toolFiltersApply() {
            assertThat(apply(processor(Map.of("tool_post_processor_type", "limit_strings", "limit", 1, "exclude_tools",
                    List.of("weather.now"))), "abc"))
                    .isEqualTo("abc");
            assertThat(apply(processor(Map.of("tool_post_processor_type", "limit_strings", "limit", 1,
                    "only_include_manuals", List.of("weather"))), "abc"))
                    .isEqualTo("a");
        }
    }
}
