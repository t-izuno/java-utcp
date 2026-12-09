package io.nncdevel.utcp.openapi;

import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Replaces local JSON references ({@code {"$ref": "#/..."}}) with the nodes they point to, recursively.
 *
 * <p>
 * A generated manual does not carry the {@code components} or {@code definitions} of the source document, so every
 * reference that can be resolved is inlined. A reference that points back to one of the references being resolved (a
 * recursive schema such as a tree node) cannot be inlined; it is kept as {@code {"$ref": ...}} at the point where the
 * cycle closes. References to other documents are kept unchanged because the converter reads only one document.
 *
 * <p>
 * Instances keep state for one conversion and are not thread-safe.
 */
final class RefResolver {

    private static final String REF = "$ref";

    private final Map<?, ?> document;
    private final Map<String, Object> resolvedByRef = new HashMap<>();
    private final Deque<String> inProgress = new ArrayDeque<>();
    private int cycleCuts;

    /**
     * Creates a resolver for a document.
     *
     * @param document the whole OpenAPI document, which local references point into
     */
    RefResolver(Map<?, ?> document) {
        this.document = document;
    }

    /**
     * Resolves a node and returns it as a JSON object.
     *
     * @param node the node, possibly {@code null}
     * @return a new map with every resolvable local reference inlined; empty when the node is not an object
     * @throws UtcpSerializerValidationException when a local reference points to nothing
     */
    Map<String, Object> resolveObject(@Nullable Object node) {
        return NodeUtils.copy(resolve(node));
    }

    /**
     * Resolves a node of any type.
     *
     * @param node the node, possibly {@code null}
     * @return the node with every resolvable local reference inlined; nested objects and arrays are new instances or
     * shared resolved instances that callers must not modify
     * @throws UtcpSerializerValidationException when a local reference points to nothing
     */
    @Nullable
    Object resolve(@Nullable Object node) {
        if (node instanceof Map<?, ?> map && map.get(REF) instanceof String ref && ref.startsWith("#")) {
            return resolveReference(ref, map);
        }
        if (node instanceof Map<?, ?> map) {
            return resolveEntries(map);
        }
        if (node instanceof List<?> list) {
            return resolveElements(list);
        }
        return node;
    }

    private List<Object> resolveElements(List<?> list) {
        List<Object> result = new ArrayList<>(list.size());
        for (Object element : list) {
            Object resolved = resolve(element);
            if (resolved != null) {
                result.add(resolved);
            }
        }
        return result;
    }

    private Map<String, Object> resolveEntries(Map<?, ?> map) {
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((key, value) -> {
            Object resolved = resolve(value);
            if (resolved != null) {
                result.put(String.valueOf(key), resolved);
            }
        });
        return result;
    }

    private @Nullable Object resolveReference(String ref, Map<?, ?> referenceNode) {
        Object target;
        if (inProgress.contains(ref)) {
            cycleCuts++;
            target = Map.of(REF, ref);
        } else {
            target = resolvedByRef.get(ref);
            if (target == null) {
                target = resolveTarget(ref);
            }
        }
        if (referenceNode.size() == 1 || !(target instanceof Map<?, ?> targetMap)) {
            return target;
        }
        // OpenAPI 3.1 allows keywords such as description next to $ref; they refine the referenced node.
        Map<String, Object> merged = NodeUtils.copy(targetMap);
        Map<?, ?> siblings = new LinkedHashMap<>(referenceNode);
        siblings.remove(REF);
        merged.putAll(resolveEntries(siblings));
        return merged;
    }

    private Object resolveTarget(String ref) {
        int cutsBefore = cycleCuts;
        inProgress.push(ref);
        Object resolved;
        try {
            resolved = resolve(lookup(ref));
        } finally {
            inProgress.pop();
        }
        Object target = Objects.requireNonNullElse(resolved, Map.of());
        // A result that contains a cycle cut depends on where resolution started, so it must not be reused elsewhere.
        if (cycleCuts == cutsBefore) {
            resolvedByRef.put(ref, target);
        }
        return target;
    }

    private Object lookup(String ref) {
        String pointer = ref.substring(1);
        if (pointer.isEmpty()) {
            return document;
        }
        if (!pointer.startsWith("/")) {
            throw unresolvable(ref);
        }
        Object node = document;
        for (String token : TextUtils.splitAll(pointer.substring(1), '/')) {
            node = child(node, decodeToken(token));
            if (node == null) {
                throw unresolvable(ref);
            }
        }
        return node;
    }

    private static @Nullable Object child(Object node, String token) {
        if (node instanceof Map<?, ?> map) {
            return map.get(token);
        }
        if (node instanceof List<?> list && TextUtils.isArrayIndex(token)) {
            int index = Integer.parseInt(token);
            if (index < list.size()) {
                return list.get(index);
            }
        }
        return null;
    }

    private static String decodeToken(String token) {
        // A JSON reference is a URI fragment: percent-decode first, then apply the JSON Pointer escapes (RFC 6901).
        String decoded = URLDecoder.decode(token.replace("+", "%2B"), StandardCharsets.UTF_8);
        return decoded.replace("~1", "/").replace("~0", "~");
    }

    private static UtcpSerializerValidationException unresolvable(String ref) {
        return new UtcpSerializerValidationException("The OpenAPI reference '" + ref + "' does not point to a node"
                + " of the document");
    }
}
