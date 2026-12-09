package io.nncdevel.utcp.data.variable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.exception.UtcpException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DotEnvVariableLoaderTest {

    @Test
    void parsesPlainAssignmentsCommentsAndExport() {
        Map<String, String> vars = DotEnvVariableLoader.parse("""
                # comment
                A=1
                export B = two
                  C=three # inline comment
                D=a#b
                F=#only comment

                INVALID LINE
                =no_key
                E=
                """);

        assertThat(vars).containsExactly(Map.entry("A", "1"), Map.entry("B", "two"), Map.entry("C", "three"), Map
                .entry("D", "a#b"), Map.entry("F", ""), Map.entry("E", ""));
    }

    @Test
    void singleQuotedValuesAreLiteral() {
        Map<String, String> vars = DotEnvVariableLoader.parse("A='x \\n # y' # comment\n");

        assertThat(vars).containsEntry("A", "x \\n # y");
    }

    @Test
    void doubleQuotedValuesUnescape() {
        Map<String, String> vars = DotEnvVariableLoader.parse("A=\"l1\\nl2\\t\\\"q\\\" \\\\ \\x\\r\"\n");

        assertThat(vars).containsEntry("A", "l1\nl2\t\"q\" \\ \\x\r");
    }

    @Test
    void doubleQuotedValuesMaySpanLines() {
        Map<String, String> vars = DotEnvVariableLoader.parse("KEY=\"-----BEGIN\nbody\n-----END\"\nNEXT=1\n");

        assertThat(vars).containsEntry("KEY", "-----BEGIN\nbody\n-----END").containsEntry("NEXT", "1");
    }

    @Test
    void crlfLineEndingsAreAccepted() {
        assertThat(DotEnvVariableLoader.parse("A=1\r\nB=2\r\n")).containsEntry("A", "1").containsEntry("B", "2");
    }

    @Test
    void laterDefinitionWins() {
        assertThat(DotEnvVariableLoader.parse("A=1\nA=2")).containsEntry("A", "2");
    }

    @Test
    void variableReferencesAreNotExpanded() {
        assertThat(DotEnvVariableLoader.parse("A=1\nB=${A}")).containsEntry("B", "${A}");
    }

    @Test
    void readsTheFileOnEveryLookup(@TempDir Path dir) throws IOException {
        Path file = dir.resolve(".env");
        Files.writeString(file, "weather_API_KEY=first\n", StandardCharsets.UTF_8);
        DotEnvVariableLoader loader = new DotEnvVariableLoader(file.toString());

        assertThat(loader.get("weather_API_KEY")).isEqualTo("first");
        Files.writeString(file, "weather_API_KEY=second\n", StandardCharsets.UTF_8);
        assertThat(loader.get("weather_API_KEY")).isEqualTo("second");
        assertThat(loader.get("OTHER")).isNull();
    }

    @Test
    void missingFileDefinesNothing(@TempDir Path dir) {
        assertThat(new DotEnvVariableLoader(dir.resolve("absent.env").toString()).get("A")).isNull();
        assertThat(new DotEnvVariableLoader(dir.toString()).get("A")).as("a directory is not a file").isNull();
    }

    @Test
    void unreadableFileIsReported(@TempDir Path dir) throws IOException {
        Path file = dir.resolve(".env");
        Files.write(file, new byte[]{(byte) 0xC3, (byte) 0x28});

        assertThatThrownBy(() -> new DotEnvVariableLoader(file.toString()).get("A")).isInstanceOf(
                UtcpException.class).hasMessageContaining(".env");
    }

    @Test
    void relativePathIsResolvedAgainstTheBaseDirectory(@TempDir Path dir) {
        DotEnvVariableLoader relative = new DotEnvVariableLoader(".env");
        DotEnvVariableLoader absolute = new DotEnvVariableLoader(dir.resolve("x.env").toString());

        assertThat(relative.resolveAgainst(dir)).isEqualTo(new DotEnvVariableLoader(dir.resolve(".env")
                .toString()));
        assertThat(absolute.resolveAgainst(Path.of("/elsewhere"))).isSameAs(absolute);
        assertThat(relative.variableLoaderType()).isEqualTo("dotenv");
    }

    @Test
    void defaultResolveAgainstReturnsTheSameLoader() {
        VariableLoader loader = new VariableLoader() {
            @Override
            public String variableLoaderType() {
                return "custom";
            }

            @Override
            public String get(String key) {
                return null;
            }
        };

        assertThat(loader.resolveAgainst(Path.of("/root"))).isSameAs(loader);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\n", "\r", "\r\n", "a", "a\n", "\na", "a\nb", "a\r\nb", "a\rb", "a\r\r\nb",
            "a\n\nb", "a\r\n\r\nb", "a\r", "\r\r", "ä\r\nö"})
    void linesSplitAtEveryLineFeedAndDropACarriageReturnBeforeIt(String content) {
        // String.split with "\r?\n" states the expected result independently of the scanner.
        assertThat(DotEnvVariableLoader.lines(content)).containsExactly(content.split("\r?\n", -1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"A=\"x\nB=1", "A='x\nB=1", "A=\"x\\\"", "A=\""})
    void unterminatedQuotedValueIsAnErrorNamingTheKeyButNotTheValue(String content) {
        assertThatThrownBy(() -> DotEnvVariableLoader.parse(content)).isInstanceOf(UtcpException.class)
                .hasMessageContaining("'A'").hasMessageContaining("line 1").hasMessageNotContaining("x");
    }
}
