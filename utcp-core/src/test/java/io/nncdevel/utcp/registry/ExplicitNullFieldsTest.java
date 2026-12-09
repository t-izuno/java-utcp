package io.nncdevel.utcp.registry;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.impl.CorePlugin;
import io.nncdevel.utcp.testsupport.TestCallTemplate;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ExplicitNullFieldsTest {

    /** Keeps an explicit null for {@code url}, while {@code note} is an ordinary optional field. */
    private static final Serializer<TestCallTemplate> KEEPS_NULL_URL = new Serializer<>() {
        @Override
        public TestCallTemplate fromMap(MapReader map) {
            String url = map.raw().containsKey("url") ? map.optString("url") : "default";
            return new TestCallTemplate(map.callTemplateName(), map.requireString("call_template_type"),
                    map.callTemplateAuth(), map.allowedCommunicationProtocols(), url);
        }

        @Override
        public Map<String, Object> toMap(TestCallTemplate value, UtcpRegistry registry) {
            Map<String, Object> map = registry.callTemplateBaseMap(value);
            map.put("url", value.url());
            map.put("note", null);
            return map;
        }

        @Override
        public Set<String> explicitNullFields() {
            return Set.of("url");
        }
    };

    private static UtcpRegistry registry() {
        UtcpRegistry registry = UtcpRegistry.of(new CorePlugin());
        registry.registerCallTemplate("keeps_null", TestCallTemplate.class, KEEPS_NULL_URL, false);
        registry.registerCallTemplate("drops_null", TestCallTemplate.class, TestCallTemplate.SERIALIZER, false);
        return registry;
    }

    @Test
    void keepsDeclaredNullAndDropsOtherNulls() {
        Map<String, Object> map = registry().callTemplateToMap(TestCallTemplate.of("t", "keeps_null", null));

        assertThat(map).containsEntry("url", null).doesNotContainKey("note");
    }

    @Test
    void declaredNullSurvivesRoundTrip() {
        UtcpRegistry registry = registry();

        CallTemplate restored = registry.callTemplateFromMap(registry.callTemplateToMap(TestCallTemplate.of("t",
                "keeps_null", null)));

        assertThat(((TestCallTemplate) restored).url()).isNull();
        assertThat(((TestCallTemplate) registry.callTemplateFromMap(Map.of("name", "t", "call_template_type",
                "keeps_null"))).url()).isEqualTo("default");
    }

    @Test
    void serializersWithoutDeclarationStillDropNulls() {
        Map<String, Object> map = registry().callTemplateToMap(TestCallTemplate.of("t", "drops_null", null));

        assertThat(map).doesNotContainKey("url");
        assertThat(TestCallTemplate.SERIALIZER.explicitNullFields()).isEmpty();
    }

    @Test
    void toolOutputKeepsDeclaredNullInNestedCallTemplate() {
        UtcpRegistry registry = registry();
        Tool tool = registry.toolFromMap(Map.of("name", "m.t", "tool_call_template", Map.of("name", "t",
                "call_template_type", "keeps_null", "url", "https://example.com")));
        Tool withNull = new Tool(tool.name(), tool.description(), tool.inputs(), tool.outputs(), tool.tags(),
                tool.averageResponseSize(), TestCallTemplate.of("t", "keeps_null", null));

        Object nested = registry.toolToMap(withNull).get("tool_call_template");

        assertThat(nested).isInstanceOf(Map.class);
        assertThat(((Map<?, ?>) nested).containsKey("url")).isTrue();
        assertThat(((Map<?, ?>) nested).get("url")).isNull();
    }
}
