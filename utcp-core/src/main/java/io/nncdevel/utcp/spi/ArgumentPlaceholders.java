package io.nncdevel.utcp.spi;

import io.nncdevel.utcp.json.JsonCodec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Replaces {@code UTCP_ARG_<name>_UTCP_ARG} placeholders in the message templates of the WebSocket, TCP, and UDP
 * protocols with tool arguments.
 *
 * <p>
 * A name has at least one character, contains no line terminator ({@code \n}, {@code \r}, {@code U+0085},
 * {@code U+2028}, {@code U+2029}), and ends at the first {@code _UTCP_ARG} after its first character. Placeholders are
 * found from left to right without overlapping. A placeholder whose name is not an argument stays unchanged. A string
 * argument is inserted as it is; any other argument, {@code null} included, is inserted as JSON text.
 *
 * <p>
 * Each string is scanned once, so text that an argument brings in is never scanned for placeholders again: with one
 * replacement pass per argument, a value containing {@code UTCP_ARG_other_UTCP_ARG} would pull a second argument into a
 * position the template did not choose.
 */
public final class ArgumentPlaceholders {

    private static final String PREFIX = "UTCP_ARG_";

    private static final String SUFFIX = "_UTCP_ARG";

    /*
     * Written as code points rather than Unicode escapes: the formatter replaces such escapes with the raw characters,
     * which are invisible in the source.
     */
    private static final char NEXT_LINE = (char) 0x85;

    private static final char LINE_SEPARATOR = (char) 0x2028;

    private static final char PARAGRAPH_SEPARATOR = (char) 0x2029;

    private ArgumentPlaceholders() {
        throw new AssertionError("not instantiable");
    }

    /**
     * Replaces the placeholders of a text template.
     *
     * <p>
     * When the template looks like JSON (its first non-blank character is <code>{</code> or {@code [}), string
     * arguments are JSON-escaped without the surrounding quotes, so that a {@code "} in an argument cannot close the
     * JSON string around the placeholder and add fields.
     *
     * @param template the template
     * @param args the arguments, by placeholder name
     * @param codec the codec that writes JSON text
     * @return the template with the placeholders replaced
     */
    public static String replaceInText(String template, Map<String, ?> args, JsonCodec codec) {
        return replace(template, args, codec, looksLikeJson(template));
    }

    /**
     * Replaces the placeholders in every string of a JSON-like template, for a template that is written as JSON
     * afterwards.
     *
     * <p>
     * Maps and lists are copied with their strings replaced; map keys and other values stay as they are. String
     * arguments are inserted without escaping, because the JSON writer escapes the whole string later.
     *
     * @param template a string, map, list, or other JSON-like value
     * @param args the arguments, by placeholder name
     * @param codec the codec that writes non-string arguments as JSON text
     * @return a copy of the template with the placeholders replaced
     */
    public static @Nullable Object replaceInJsonValue(@Nullable Object template, Map<String, ?> args,
            JsonCodec codec) {
        if (template instanceof String text) {
            return replace(text, args, codec, false);
        }
        if (template instanceof Map<?, ?> map) {
            Map<String, @Nullable Object> result = new LinkedHashMap<>();
            map.forEach((k, v) -> result.put(String.valueOf(k), replaceInJsonValue(v, args, codec)));
            return result;
        }
        if (template instanceof List<?> list) {
            List<@Nullable Object> result = new ArrayList<>(list.size());
            list.forEach(item -> result.add(replaceInJsonValue(item, args, codec)));
            return result;
        }
        return template;
    }

    private static String replace(String text, Map<String, ?> args, JsonCodec codec, boolean jsonStringContext) {
        StringBuilder sb = new StringBuilder(text.length());
        int copied = 0;
        int start = text.indexOf(PREFIX);
        while (start >= 0) {
            int end = placeholderEnd(text, start);
            if (end < 0) {
                start = text.indexOf(PREFIX, start + 1);
                continue;
            }
            String name = text.substring(start + PREFIX.length(), end - SUFFIX.length());
            sb.append(text, copied, start);
            if (args.containsKey(name)) {
                sb.append(argumentText(args.get(name), codec, jsonStringContext));
            } else {
                sb.append(text, start, end);
            }
            copied = end;
            start = text.indexOf(PREFIX, end);
        }
        return sb.append(text, copied, text.length()).toString();
    }

    /** Returns the index just after the placeholder that starts at {@code start}, or -1 when its name is incomplete. */
    private static int placeholderEnd(String text, int start) {
        int nameStart = start + PREFIX.length();
        int suffix = text.indexOf(SUFFIX, nameStart + 1);
        if (suffix < 0 || containsLineTerminator(text, nameStart, suffix)) {
            return -1;
        }
        return suffix + SUFFIX.length();
    }

    private static boolean containsLineTerminator(String text, int from, int to) {
        for (int i = from; i < to; i++) {
            if (isLineTerminator(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLineTerminator(char ch) {
        return ch == '\n' || ch == '\r' || ch == NEXT_LINE || ch == LINE_SEPARATOR || ch == PARAGRAPH_SEPARATOR;
    }

    private static String argumentText(@Nullable Object value, JsonCodec codec, boolean jsonStringContext) {
        if (!(value instanceof String text)) {
            return codec.writeJson(value);
        }
        if (!jsonStringContext) {
            return text;
        }
        String quoted = codec.writeJson(text);
        return quoted.substring(1, quoted.length() - 1);
    }

    private static boolean looksLikeJson(String text) {
        String stripped = text.stripLeading();
        return !stripped.isEmpty() && (stripped.charAt(0) == '{' || stripped.charAt(0) == '[');
    }
}
