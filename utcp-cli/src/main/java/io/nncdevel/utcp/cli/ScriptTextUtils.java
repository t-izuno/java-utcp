package io.nncdevel.utcp.cli;

/**
 * Copies spans of a command while a {@link ShellDialect} scans it character by character.
 */
final class ScriptTextUtils {

    private ScriptTextUtils() {
        throw new AssertionError("No instances");
    }

    /**
     * Copies up to {@code length} characters starting at {@code start}, stopping at the end of the command.
     *
     * @param command the command
     * @param start the index of the first character to copy
     * @param length the number of characters to copy
     * @param out receives the characters
     * @return the index after the copied characters
     */
    static int copy(String command, int start, int length, StringBuilder out) {
        int end = Math.min(command.length(), start + length);
        out.append(command, start, end);
        return end;
    }

    /**
     * Copies a line comment up to the end of its line, without the line break, or to the end of the command on the last
     * line.
     *
     * @param command the command
     * @param start the index of the character that starts the comment
     * @param out receives the comment
     * @return the index of the line break, or the length of the command
     */
    static int copyLineComment(String command, int start, StringBuilder out) {
        int end = command.indexOf('\n', start);
        if (end < 0) {
            return copy(command, start, command.length() - start, out);
        }
        return copy(command, start, end - start, out);
    }
}
