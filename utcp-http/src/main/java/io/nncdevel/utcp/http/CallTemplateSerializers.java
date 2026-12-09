package io.nncdevel.utcp.http;

import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.registry.MapReader;
import io.nncdevel.utcp.registry.Serializer;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Serializers of the call templates of this module. Field names, types, and defaults follow the API reference
 * ({@code docs/api/plugins/communication_protocols/http}) and the key field tables of the protocol pages.
 */
final class CallTemplateSerializers {

    /** Converts {@code http} call templates. */
    static final Serializer<HttpCallTemplate> HTTP = new Serializer<>() {
        @Override
        public HttpCallTemplate fromMap(MapReader map) {
            String method = map.optEnum("http_method", HttpCallTemplate.DEFAULT_HTTP_METHOD.toLowerCase(Locale.ROOT),
                    lowerCase(HttpCallTemplate.HTTP_METHODS));
            return new HttpCallTemplate(map.callTemplateName(), method.toUpperCase(Locale.ROOT), map.requireString(
                    "url"), map.optString("content_type", HttpCallTemplate.DEFAULT_CONTENT_TYPE),
                    map
                            .callTemplateAuth(),
                    map.optAuth("auth_tools"), map.optStringMap("headers"), map
                            .optString("body_field"),
                    map.optStringList("header_fields"), map
                            .allowedCommunicationProtocols());
        }

        @Override
        public Map<String, Object> toMap(HttpCallTemplate value, UtcpRegistry registry) {
            Map<String, Object> map = registry.callTemplateBaseMap(value);
            map.put("http_method", value.httpMethod());
            map.put("url", value.url());
            map.put("content_type", value.contentType());
            Auth authTools = value.authTools();
            if (authTools != null) {
                map.put("auth_tools", registry.authToMap(authTools));
            }
            map.put("headers", value.headers());
            map.put("body_field", value.bodyField());
            map.put("header_fields", value.headerFields());
            return map;
        }
    };

    /** Converts {@code sse} call templates. */
    static final Serializer<SseCallTemplate> SSE = new Serializer<>() {
        @Override
        public SseCallTemplate fromMap(MapReader map) {
            int retryTimeout = map.optInt("retry_timeout", SseCallTemplate.DEFAULT_RETRY_TIMEOUT);
            if (retryTimeout < 0) {
                throw map.error("retry_timeout", "must not be negative");
            }
            return new SseCallTemplate(map.callTemplateName(), map.requireString("url"), map.optString("event_type"),
                    map.optBoolean("reconnect", true), retryTimeout, map.callTemplateAuth(), map.optStringMap(
                            "headers"),
                    map.optString("body_field"), map.optStringList("header_fields"), map
                            .allowedCommunicationProtocols());
        }

        @Override
        public Map<String, Object> toMap(SseCallTemplate value, UtcpRegistry registry) {
            Map<String, Object> map = registry.callTemplateBaseMap(value);
            map.put("url", value.url());
            map.put("event_type", value.eventType());
            map.put("reconnect", value.reconnect());
            map.put("retry_timeout", value.retryTimeout());
            map.put("headers", value.headers());
            map.put("body_field", value.bodyField());
            map.put("header_fields", value.headerFields());
            return map;
        }
    };

    /** Converts {@code streamable_http} call templates. */
    static final Serializer<StreamableHttpCallTemplate> STREAMABLE_HTTP = new Serializer<>() {
        @Override
        public StreamableHttpCallTemplate fromMap(MapReader map) {
            String method = map.optEnum("http_method", "get", lowerCase(StreamableHttpCallTemplate.HTTP_METHODS));
            int chunkSize = map.optInt("chunk_size", StreamableHttpCallTemplate.DEFAULT_CHUNK_SIZE);
            if (chunkSize <= 0) {
                throw map.error("chunk_size", "must be positive");
            }
            int timeout = map.optInt("timeout", StreamableHttpCallTemplate.DEFAULT_TIMEOUT);
            if (timeout <= 0) {
                throw map.error("timeout", "must be positive");
            }
            return new StreamableHttpCallTemplate(map.callTemplateName(), map.requireString("url"), method.toUpperCase(
                    Locale.ROOT), map.optString("content_type", StreamableHttpCallTemplate.DEFAULT_CONTENT_TYPE),
                    chunkSize, timeout, map.optStringMap("headers"), map.callTemplateAuth(), map.optString(
                            "body_field"),
                    map.optStringList("header_fields"), map.allowedCommunicationProtocols());
        }

        @Override
        public Map<String, Object> toMap(StreamableHttpCallTemplate value, UtcpRegistry registry) {
            Map<String, Object> map = registry.callTemplateBaseMap(value);
            map.put("url", value.url());
            map.put("http_method", value.httpMethod());
            map.put("content_type", value.contentType());
            map.put("chunk_size", value.chunkSize());
            map.put("timeout", value.timeout());
            map.put("headers", value.headers());
            map.put("body_field", value.bodyField());
            map.put("header_fields", value.headerFields());
            return map;
        }
    };

    /** Returns the methods in the lower case of the JSON form, which {@link MapReader#optEnum} compares against. */
    private static String[] lowerCase(Set<String> methods) {
        return methods.stream().map(method -> method.toLowerCase(Locale.ROOT)).toArray(String[]::new);
    }

    private CallTemplateSerializers() {
        throw new AssertionError("not instantiable");
    }
}
