package io.nncdevel.utcp.openapi;

import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.Map;
import java.util.NoSuchElementException;

/** Parses OpenAPI documents written as YAML text blocks and gives access to the converted tools. */
final class Fixtures {

    static final UtcpRegistry REGISTRY = TestHttpCallTemplate.registry();

    private Fixtures() {
    }

    static Map<String, Object> yaml(String text) {
        return REGISTRY.jsonCodec().parseYamlObject(text);
    }

    static UtcpManual convert(String yaml) {
        return OpenApiConverter.builder(yaml(yaml), REGISTRY).build().convert();
    }

    static UtcpManual convert(String yaml, String specUrl) {
        return OpenApiConverter.builder(yaml(yaml), REGISTRY).specUrl(specUrl).build().convert();
    }

    static Tool tool(UtcpManual manual, String name) {
        return manual.tools().stream().filter(t -> t.name().equals(name)).findFirst()
                .orElseThrow(() -> new NoSuchElementException(name + " in " + manual.tools()));
    }

    static Map<String, Object> template(Tool tool) {
        return REGISTRY.callTemplateToMap(tool.toolCallTemplate());
    }

    static Map<String, Object> template(UtcpManual manual, String toolName) {
        return template(tool(manual, toolName));
    }
}
