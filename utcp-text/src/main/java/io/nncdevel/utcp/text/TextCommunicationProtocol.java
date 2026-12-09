package io.nncdevel.utcp.text;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.openapi.OpenApiConverter;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.spi.CommunicationProtocol;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The {@code text} protocol: parses the {@code content} of a {@link TextCallTemplate} into a manual, and returns that
 * content when a tool with a text call template is called.
 *
 * <p>
 * Content is read as JSON first and as YAML when it is not a JSON object. A document with the top-level field
 * {@code openapi} or {@code swagger} is converted with {@link OpenApiConverter}, with the template's {@code base_url}
 * replacing the base URL of every operation when set; any other document must be a UTCP manual, and {@code base_url}
 * does not apply to it. The protocol keeps no state, so one instance is shared by every client.
 *
 * @since 0.1.0
 */
public final class TextCommunicationProtocol implements CommunicationProtocol {

    private final UtcpRegistry registry;

    /**
     * Creates the protocol.
     *
     * @param registry the registry that converts manuals and generated call templates, and whose
     *     {@link UtcpRegistry#jsonCodec()} parses the content; must not be {@code null}
     * @throws NullPointerException if {@code registry} is {@code null}
     */
    public TextCommunicationProtocol(UtcpRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    /**
     * Parses the template's content into a manual.
     *
     * @param caller the client
     * @param manualCallTemplate the call template; must be a {@link TextCallTemplate}
     * @return the manual, or a failed result when the content cannot be parsed, is not a valid manual, or cannot be
     * converted from OpenAPI
     * @throws IllegalArgumentException if the template is not a {@link TextCallTemplate}
     */
    @Override
    public RegisterManualResult registerManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        TextCallTemplate template = textTemplate(manualCallTemplate);
        try {
            return RegisterManualResult.success(template, toManual(template));
        } catch (UtcpException | IllegalArgumentException e) {
            return RegisterManualResult.failure(template, List.of("Cannot read the text manual '" + template.name()
                    + "': " + e.getMessage()));
        }
    }

    /**
     * Does nothing: the protocol holds no resources per manual.
     *
     * @param caller the client
     * @param manualCallTemplate the call template
     */
    @Override
    public void deregisterManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        // Nothing was acquired at registration.
    }

    /**
     * Returns the content of the tool's call template.
     *
     * @param caller the client
     * @param toolName the tool name
     * @param toolArgs the arguments; ignored
     * @param toolCallTemplate the call template; must be a {@link TextCallTemplate}
     * @return the template's {@code content}
     * @throws IllegalArgumentException if the template is not a {@link TextCallTemplate}
     */
    @Override
    public Object callTool(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        return textTemplate(toolCallTemplate).content();
    }

    /**
     * Returns the content of the tool's call template as a stream of one element.
     *
     * @param caller the client
     * @param toolName the tool name
     * @param toolArgs the arguments; ignored
     * @param toolCallTemplate the call template; must be a {@link TextCallTemplate}
     * @return a stream with the template's {@code content}
     * @throws IllegalArgumentException if the template is not a {@link TextCallTemplate}
     */
    @Override
    public ToolStream callToolStreaming(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        return ToolStream.of(List.of(textTemplate(toolCallTemplate).content()));
    }

    private UtcpManual toManual(TextCallTemplate template) {
        Map<String, Object> document = parse(template.content());
        if (!OpenApiConverter.isOpenApiDocument(document)) {
            return registry.manualFromMap(document);
        }
        return OpenApiConverter.builder(document, registry).callTemplateName(template.name()).authTools(template
                .authTools()).baseUrl(template.baseUrl()).build().convert();
    }

    /** Parses the content as a JSON object, or as a YAML mapping when it is not a JSON object. */
    private Map<String, Object> parse(String content) {
        JsonCodec codec = registry.jsonCodec();
        try {
            return codec.parseJsonObject(content);
        } catch (UtcpSerializerValidationException jsonError) {
            try {
                return codec.parseYamlObject(content);
            } catch (UtcpSerializerValidationException yamlError) {
                UtcpSerializerValidationException error = new UtcpSerializerValidationException(
                        "The content is neither a JSON object nor a YAML mapping (JSON: " + jsonError.getMessage()
                                + "; YAML: " + yamlError.getMessage() + ")",
                        yamlError);
                error.addSuppressed(jsonError);
                throw error;
            }
        }
    }

    private static TextCallTemplate textTemplate(CallTemplate callTemplate) {
        if (callTemplate instanceof TextCallTemplate text) {
            return text;
        }
        throw new IllegalArgumentException("The text protocol requires a TextCallTemplate, not " + callTemplate
                .getClass().getName());
    }
}
