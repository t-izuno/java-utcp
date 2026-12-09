package io.nncdevel.utcp.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.json.JacksonJsonCodec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PowerShellDialectTest {

    private static final String REF = "${env:__UTCP_ARG_n0_x}";

    private final PowerShellDialect dialect = new PowerShellDialect("pwsh");

    private static ArgumentBindings bindings() {
        return new ArgumentBindings(Map.of("x", "v"), JacksonJsonCodec.create(), "n0");
    }

    private String substitute(String command) {
        return dialect.substitute(command, bindings());
    }

    @Test
    void barePlaceholderBecomesBracedEnvironmentReference() {
        assertThat(substitute("Get-ChildItem UTCP_ARG_x_UTCP_END")).isEqualTo("Get-ChildItem " + REF);
    }

    @Test
    void placeholderInDoubleQuotesBecomesBracedEnvironmentReference() {
        assertThat(substitute("Write-Output \"a UTCP_ARG_x_UTCP_END b\"")).isEqualTo("Write-Output \"a " + REF
                + " b\"");
    }

    @Test
    void lettersAfterThePlaceholderStayOutsideTheVariableName() {
        assertThat(substitute("\"URL=UTCP_ARG_x_UTCP_END123\"")).isEqualTo("\"URL=" + REF + "123\"");
    }

    @Test
    void placeholderInSingleQuotesIsRejected() {
        assertThatThrownBy(() -> substitute("Write-Output 'UTCP_ARG_x_UTCP_END'"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("double-quoted");
    }

    @Test
    void placeholderInTypographicSingleQuotesIsRejected() {
        assertThatThrownBy(() -> substitute("Write-Output ‘UTCP_ARG_x_UTCP_END’"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void placeholderAfterADoubledSingleQuoteIsStillInsideTheString() {
        assertThatThrownBy(() -> substitute("'it''s UTCP_ARG_x_UTCP_END'"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void placeholderAfterAStringWithADoubledSingleQuoteIsOutsideIt() {
        assertThat(substitute("'it''s' UTCP_ARG_x_UTCP_END")).isEqualTo("'it''s' " + REF);
    }

    @Test
    void escapedDoubleQuoteDoesNotEndTheString() {
        assertThat(substitute("\"a`\" ' UTCP_ARG_x_UTCP_END\"")).isEqualTo("\"a`\" ' " + REF + "\"");
    }

    @Test
    void doubledDoubleQuoteDoesNotEndTheString() {
        assertThat(substitute("\"a\"\"' UTCP_ARG_x_UTCP_END\"")).isEqualTo("\"a\"\"' " + REF + "\"");
    }

    @Test
    void escapedSingleQuoteOutsideQuotesDoesNotStartAString() {
        assertThat(substitute("`' UTCP_ARG_x_UTCP_END")).isEqualTo("`' " + REF);
    }

    @Test
    void singleQuotesInsideASubExpressionInDoubleQuotesRejectThePlaceholder() {
        assertThatThrownBy(() -> substitute("\"$( 'UTCP_ARG_x_UTCP_END' )\""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nestedParenthesesStayInsideTheSubExpression() {
        assertThat(substitute("\"$( (1) ) UTCP_ARG_x_UTCP_END\"")).isEqualTo("\"$( (1) ) " + REF + "\"");
    }

    @Test
    void placeholderInSingleQuotedHereStringIsRejected() {
        assertThatThrownBy(() -> substitute("@'\nUTCP_ARG_x_UTCP_END\n'@"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void placeholderAfterSingleQuotedHereStringIsAccepted() {
        assertThat(substitute("@'\na\n'@ UTCP_ARG_x_UTCP_END")).isEqualTo("@'\na\n'@ " + REF);
    }

    @Test
    void placeholderInDoubleQuotedHereStringExpands() {
        assertThat(substitute("@\"\n' UTCP_ARG_x_UTCP_END\n\"@ 'b'")).isEqualTo("@\"\n' " + REF + "\n\"@ 'b'");
    }

    @Test
    void atSignWithoutLineBreakIsNotAHereString() {
        assertThat(substitute("@'a' UTCP_ARG_x_UTCP_END")).isEqualTo("@'a' " + REF);
    }

    @Test
    void quoteInLineCommentDoesNotChangeTheStateOfTheNextLine() {
        assertThat(substitute("Get-Date # don't\nUTCP_ARG_x_UTCP_END")).isEqualTo("Get-Date # don't\n" + REF);
    }

    @Test
    void quoteInBlockCommentDoesNotChangeTheState() {
        assertThat(substitute("<# it's #> UTCP_ARG_x_UTCP_END")).isEqualTo("<# it's #> " + REF);
    }

    @Test
    void scriptStopsOnErrorsAndWritesAppendedOutputs() {
        ShellScript script = dialect.buildScript(List.of(CommandStep.of("Set-Location /"),
                CommandStep.of("Get-Location")), bindings());
        assertThat(script.outputFileVariable()).isNull();
        assertThat(script.text()).startsWith("$ErrorActionPreference = 'Stop'")
                .contains("$CMD_0_OUTPUT = (. {\nSet-Location /\n} | Out-String)")
                .contains("-ne 0) { exit $")
                .contains("Write-Output $CMD_1_OUTPUT")
                .doesNotContain("Write-Output $CMD_0_OUTPUT");
    }

    @Test
    void commandLineCarriesTheScriptEncoded() {
        List<String> line = dialect.commandLine("Write-Output \"é\"");
        assertThat(line).startsWith("pwsh", "-NoProfile", "-NonInteractive", "-EncodedCommand");
        assertThat(new String(Base64.getDecoder().decode(line.get(4)), StandardCharsets.UTF_16LE))
                .isEqualTo("Write-Output \"é\"");
    }

    @Test
    void defaultInheritedVariablesIncludePathTempAndAppData() {
        assertThat(dialect.defaultInheritedVariables()).contains("PATH", "TEMP", "APPDATA");
    }

    @Test
    void unclosedSingleQuotedHereStringEndingWithALineBreakIsCopied() {
        assertThat(substitute("UTCP_ARG_x_UTCP_END @'\na\n")).isEqualTo(REF + " @'\na\n");
    }

    @Test
    void lineStartingWithAQuoteWithoutAtSignDoesNotCloseASingleQuotedHereString() {
        assertThatThrownBy(() -> substitute("@'\n'a UTCP_ARG_x_UTCP_END\n'@"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unclosedDoubleQuotedHereStringEndingWithALineBreakIsCopied() {
        assertThat(substitute("UTCP_ARG_x_UTCP_END @\"\na\n")).isEqualTo(REF + " @\"\na\n");
    }

    @Test
    void lineStartingWithAQuoteWithoutAtSignDoesNotCloseADoubleQuotedHereString() {
        assertThat(substitute("@\"\n\"a ' UTCP_ARG_x_UTCP_END\n\"@")).isEqualTo("@\"\n\"a ' " + REF + "\n\"@");
    }

    @Test
    void placeholderAfterAClosedDoubleQuotedStringIsOutsideIt() {
        assertThat(substitute("\"a\" UTCP_ARG_x_UTCP_END")).isEqualTo("\"a\" " + REF);
    }

    @Test
    void atSignAtTheEndOfTheCommandIsCopied() {
        assertThat(substitute("UTCP_ARG_x_UTCP_END @")).isEqualTo(REF + " @");
    }

    @Test
    void atSignBeforeABraceIsNotAHereString() {
        assertThat(substitute("@{a = 1} UTCP_ARG_x_UTCP_END")).isEqualTo("@{a = 1} " + REF);
    }

    @Test
    void lineCommentAtTheStartOfTheCommandIsSkipped() {
        assertThat(substitute("# don't\nUTCP_ARG_x_UTCP_END")).isEqualTo("# don't\n" + REF);
    }

    @Test
    void lineCommentAfterASemicolonIsSkipped() {
        assertThat(substitute("Get-Date;# don't\nUTCP_ARG_x_UTCP_END")).isEqualTo("Get-Date;# don't\n" + REF);
    }

    @Test
    void hashInsideAWordIsNotAComment() {
        assertThatThrownBy(() -> substitute("Write-Output a#' UTCP_ARG_x_UTCP_END'"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void hereStringOpenerFollowedByBlanksBeforeTheLineBreakStartsAHereString() {
        assertThatThrownBy(() -> substitute("@' \t\nUTCP_ARG_x_UTCP_END\n'@"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void hereStringOpenerFollowedByCarriageReturnStartsAHereString() {
        assertThatThrownBy(() -> substitute("@'\r\nUTCP_ARG_x_UTCP_END\r\n'@"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void hereStringOpenerFollowedOnlyByBlanksAtTheEndIsNotAHereString() {
        assertThat(substitute("UTCP_ARG_x_UTCP_END @' ")).isEqualTo(REF + " @' ");
    }

    @Test
    void unclosedBlockCommentIsCopiedToTheEnd() {
        assertThat(substitute("UTCP_ARG_x_UTCP_END <# it's")).isEqualTo(REF + " <# it's");
    }

    @Test
    void unmatchedClosingParenthesisOutsideASubExpressionKeepsTheContext() {
        assertThat(substitute(") UTCP_ARG_x_UTCP_END")).isEqualTo(") " + REF);
    }
}
