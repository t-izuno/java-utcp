package io.nncdevel.utcp.openapi;

import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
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
 * Resolved targets are shared, so the resolved document stays as small as the source, but the manual holds a copy of
 * every schema at each place it is used. A small document whose references fan out (A uses B twice, B uses C twice, and
 * so on) therefore expands exponentially; the converter refuses a document whose resolved nodes, counted with every
 * repetition, exceed {@value #MAX_EXPANDED_NODES} in one conversion.
 *
 * <p>
 * Resolution follows a reference into its target recursively, so the converter also refuses a reference that starts a
 * chain of more than {@value #MAX_REFERENCE_DEPTH} nested references (A's target refers to B, B's to C, and so on). The
 * length of a chain is remembered with each cached target, so the limit holds however the document's operations are
 * ordered, and not only for references followed in one recursion.
 *
 * <p>
 * Instances keep state for one conversion and are not thread-safe.
 */
final class RefResolver {

    /** The most nodes the resolved parts of one document may expand to, counting each repetition of a target. */
    static final long MAX_EXPANDED_NODES = 1_000_000;

    /**
     * The most references a chain may nest, counting the first. It keeps the recursion that follows the chain, and the
     * nesting of the inlined result, within what a thread stack holds.
     */
    static final int MAX_REFERENCE_DEPTH = 64;

    /** The most digits an array index may have, so that it always fits an {@code int}. */
    private static final int MAX_INDEX_DIGITS = 9;

    private static final String REF = "$ref";

    private final Map<?, ?> document;
    private final Map<String, Object> resolvedByRef = new HashMap<>();
    private final Map<String, Integer> chainDepthByRef = new HashMap<>();
    /** For each target being resolved, the longest chain among the references found directly inside it so far. */
    private final Deque<Integer> deepestInnerChains = new ArrayDeque<>();
    private final Deque<String> inProgress = new ArrayDeque<>();
    private final IdentityHashMap<Object, Long> expandedSizes = new IdentityHashMap<>();
    private long expandedTotal;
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
     * @throws UtcpSerializerValidationException when a local reference points to nothing or starts a chain of more than
     *     {@value #MAX_REFERENCE_DEPTH} references, or the nodes resolved by this resolver so far expand to more than
     *     {@value #MAX_EXPANDED_NODES}
     */
    Map<String, Object> resolveObject(@Nullable Object node) {
        Object resolved = resolve(node);
        expandedTotal = requireWithinLimit(expandedTotal + expandedSize(resolved));
        return NodeUtils.copy(resolved);
    }

    /**
     * Resolves a node of any type.
     *
     * @param node the node, possibly {@code null}
     * @return the node with every resolvable local reference inlined; nested objects and arrays are new instances or
     * shared resolved instances that callers must not modify
     * @throws UtcpSerializerValidationException when a local reference points to nothing or starts a chain of more than
     *     {@value #MAX_REFERENCE_DEPTH} references, or the node expands to more than {@value #MAX_EXPANDED_NODES} nodes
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
        long size = 1;
        for (Object element : list) {
            Object resolved = resolve(element);
            if (resolved != null) {
                size = requireWithinLimit(size + expandedSize(resolved));
                result.add(resolved);
            }
        }
        expandedSizes.put(result, size);
        return result;
    }

    private Map<String, Object> resolveEntries(Map<?, ?> map) {
        Map<String, Object> result = new LinkedHashMap<>();
        long size = 1;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            Object resolved = resolve(entry.getValue());
            if (resolved != null) {
                size = requireWithinLimit(size + expandedSize(resolved));
                result.put(String.valueOf(entry.getKey()), resolved);
            }
        }
        expandedSizes.put(result, size);
        return result;
    }

    /**
     * Returns how many nodes a resolved node holds once every shared target is copied: one for the node, plus the sizes
     * of its values. Containers built by this resolver are looked up; others are small constants.
     */
    private long expandedSize(@Nullable Object node) {
        Long known = expandedSizes.get(node);
        if (known != null) {
            return known;
        }
        long size = 1;
        if (node instanceof Map<?, ?> map) {
            for (Object value : map.values()) {
                size += expandedSize(value);
            }
        } else if (node instanceof List<?> list) {
            for (Object element : list) {
                size += expandedSize(element);
            }
        }
        return size;
    }

    private static long requireWithinLimit(long size) {
        if (size > MAX_EXPANDED_NODES) {
            throw new UtcpSerializerValidationException("The OpenAPI document expands to more than "
                    + MAX_EXPANDED_NODES + " nodes when its references are inlined");
        }
        return size;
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
            } else {
                recordInnerChain(Objects.requireNonNull(chainDepthByRef.get(ref)));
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
        expandedSizes.put(merged, requireWithinLimit(expandedSize(merged)));
        return merged;
    }

    private Object resolveTarget(String ref) {
        if (inProgress.size() == MAX_REFERENCE_DEPTH) {
            throw tooDeep(ref);
        }
        int cutsBefore = cycleCuts;
        inProgress.push(ref);
        deepestInnerChains.push(0);
        Object resolved;
        int chainDepth;
        try {
            resolved = resolve(lookup(ref));
        } finally {
            inProgress.pop();
            chainDepth = deepestInnerChains.pop() + 1;
        }
        if (chainDepth > MAX_REFERENCE_DEPTH) {
            throw tooDeep(ref);
        }
        recordInnerChain(chainDepth);
        Object target = Objects.requireNonNullElse(resolved, Map.of());
        // A result that contains a cycle cut depends on where resolution started, so it must not be reused elsewhere.
        if (cycleCuts == cutsBefore) {
            resolvedByRef.put(ref, target);
            chainDepthByRef.put(ref, chainDepth);
        }
        return target;
    }

    /** Records a chain that starts directly inside the target being resolved, if any. */
    private void recordInnerChain(int chainDepth) {
        Integer deepest = deepestInnerChains.poll();
        if (deepest != null) {
            deepestInnerChains.push(Math.max(deepest, chainDepth));
        }
    }

    private static UtcpSerializerValidationException tooDeep(String ref) {
        return new UtcpSerializerValidationException("The OpenAPI references nest more than " + MAX_REFERENCE_DEPTH
                + " deep at '" + ref + "'");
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
        for (String token : splitAll(pointer.substring(1))) {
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
        if (node instanceof List<?> list && isArrayIndex(token)) {
            int index = Integer.parseInt(token);
            if (index < list.size()) {
                return list.get(index);
            }
        }
        return null;
    }

    /** Splits a JSON Pointer at every {@code /}, keeping empty tokens, which name the key {@code ""}. */
    private static List<String> splitAll(String text) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        int next = text.indexOf('/');
        while (next >= 0) {
            parts.add(text.substring(start, next));
            start = next + 1;
            next = text.indexOf('/', start);
        }
        parts.add(text.substring(start));
        return parts;
    }

    /**
     * Tells whether a JSON Pointer token is an array index that fits an {@code int}: {@code 0}, or up to
     * {@value #MAX_INDEX_DIGITS} ASCII digits without a leading zero (RFC 6901).
     */
    private static boolean isArrayIndex(String token) {
        if (token.isEmpty() || token.length() > MAX_INDEX_DIGITS) {
            return false;
        }
        if (token.charAt(0) == '0') {
            return token.length() == 1;
        }
        for (int i = 0; i < token.length(); i++) {
            if (!TextUtils.isAsciiDigit(token.charAt(i))) {
                return false;
            }
        }
        return true;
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
