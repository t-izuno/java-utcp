package io.nncdevel.utcp.impl;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Finds {@code ${NAME}} and {@code $NAME} references in a string. A name is one or more ASCII letters, ASCII digits, or
 * underscores. A {@code $} that starts no reference, including an unterminated {@code ${NAME}}, is ordinary text, and
 * the search goes on at the next character. References do not overlap: the search resumes after the end of each one.
 */
final class VariableReferences {

    private VariableReferences() {
    }

    /**
     * Lists the references of a string from left to right.
     *
     * @param text the string
     * @return the references
     */
    static List<Reference> find(String text) {
        List<Reference> references = new ArrayList<>();
        int dollar = text.indexOf('$');
        while (dollar >= 0) {
            Reference reference = referenceAt(text, dollar);
            int next = dollar + 1;
            if (reference != null) {
                references.add(reference);
                next = reference.end();
            }
            dollar = text.indexOf('$', next);
        }
        return references;
    }

    /** Returns the reference that starts with the {@code $} at {@code dollar}, or {@code null} when none does. */
    private static @Nullable Reference referenceAt(String text, int dollar) {
        int nameStart = dollar + 1;
        if (nameStart < text.length() && text.charAt(nameStart) == '{') {
            return bracedReferenceAt(text, dollar);
        }
        int nameEnd = nameEnd(text, nameStart);
        if (nameEnd == nameStart) {
            return null;
        }
        return new Reference(dollar, nameEnd, text.substring(nameStart, nameEnd));
    }

    private static @Nullable Reference bracedReferenceAt(String text, int dollar) {
        int nameStart = dollar + 2;
        int nameEnd = nameEnd(text, nameStart);
        if (nameEnd == nameStart || nameEnd == text.length() || text.charAt(nameEnd) != '}') {
            return null;
        }
        return new Reference(dollar, nameEnd + 1, text.substring(nameStart, nameEnd));
    }

    private static int nameEnd(String text, int start) {
        int end = start;
        while (end < text.length() && isNameCharacter(text.charAt(end))) {
            end++;
        }
        return end;
    }

    /**
     * Tells whether a character may appear in a variable name.
     *
     * @param c the character
     * @return {@code true} for ASCII letters, ASCII digits, and the underscore
     */
    static boolean isNameCharacter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
    }

    /**
     * One reference.
     *
     * @param start the index of its {@code $}
     * @param end the index after its last character
     * @param name the variable name
     */
    record Reference(int start, int end, String name) {
    }
}
