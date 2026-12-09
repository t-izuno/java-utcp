package io.nncdevel.utcp.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.json.JacksonJsonCodec;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BashDialectTest {

    private static final String NONCE = "n0";
    private static final String VAR = "__UTCP_ARG_n0_x";

    private final BashDialect dialect = new BashDialect("bash");

    private static ArgumentBindings bindings(Map<String, ?> args) {
        return new ArgumentBindings(args, JacksonJsonCodec.create(), NONCE);
    }

    private String substitute(String command) {
        return dialect.substitute(command, bindings(Map.of("x", "v", "y", "w")));
    }

    @Test
    void barePlaceholderBecomesQuotedReference() {
        assertThat(substitute("echo UTCP_ARG_x_UTCP_END")).isEqualTo("echo \"$" + VAR + "\"");
    }

    @Test
    void placeholderInDoubleQuotesBecomesBracedReference() {
        assertThat(substitute("echo \"a UTCP_ARG_x_UTCP_END b\"")).isEqualTo("echo \"a ${" + VAR + "} b\"");
    }

    @Test
    void placeholderInSingleQuotesClosesAndReopensTheQuotes() {
        assertThat(substitute("echo 'a UTCP_ARG_x_UTCP_END b'")).isEqualTo("echo 'a '\"$" + VAR + "\"' b'");
    }

    @Test
    void placeholderInAnsiCQuotesReopensAnsiCQuotes() {
        assertThat(substitute("echo $'a\\'UTCP_ARG_x_UTCP_END'")).isEqualTo("echo $'a\\''\"$" + VAR + "\"$''");
    }

    @Test
    void escapedDoubleQuoteDoesNotEndTheString() {
        assertThat(substitute("echo \"a\\\" UTCP_ARG_x_UTCP_END\"")).isEqualTo("echo \"a\\\" ${" + VAR + "}\"");
    }

    @Test
    void escapedQuoteOutsideQuotesDoesNotStartAString() {
        assertThat(substitute("echo \\\" UTCP_ARG_x_UTCP_END")).isEqualTo("echo \\\" \"$" + VAR + "\"");
    }

    @Test
    void singleQuoteInsideDoubleQuotesIsLiteral() {
        assertThat(substitute("echo \"it's UTCP_ARG_x_UTCP_END\"")).isEqualTo("echo \"it's ${" + VAR + "}\"");
    }

    @Test
    void commandSubstitutionInsideDoubleQuotesStartsAnUnquotedContext() {
        assertThat(substitute("echo \"$(cat UTCP_ARG_x_UTCP_END) UTCP_ARG_x_UTCP_END\""))
                .isEqualTo("echo \"$(cat \"$" + VAR + "\") ${" + VAR + "}\"");
    }

    @Test
    void nestedParenthesesStayInsideTheCommandSubstitution() {
        assertThat(substitute("echo \"$( (cd /; ls) UTCP_ARG_x_UTCP_END)\""))
                .isEqualTo("echo \"$( (cd /; ls) \"$" + VAR + "\")\"");
    }

    @Test
    void backticksInsideDoubleQuotesStartAnUnquotedContext() {
        assertThat(substitute("echo \"`echo UTCP_ARG_x_UTCP_END` UTCP_ARG_x_UTCP_END\""))
                .isEqualTo("echo \"`echo \"$" + VAR + "\"` ${" + VAR + "}\"");
    }

    @Test
    void backticksOutsideQuotesOpenAndClose() {
        assertThat(substitute("`echo UTCP_ARG_x_UTCP_END` UTCP_ARG_x_UTCP_END"))
                .isEqualTo("`echo \"$" + VAR + "\"` \"$" + VAR + "\"");
    }

    @Test
    void quoteInCommentDoesNotChangeTheStateOfTheNextLine() {
        assertThat(substitute("true # don't\necho UTCP_ARG_x_UTCP_END"))
                .isEqualTo("true # don't\necho \"$" + VAR + "\"");
    }

    @Test
    void hashInsideAWordIsNotAComment() {
        assertThat(substitute("echo a#'UTCP_ARG_x_UTCP_END'")).isEqualTo("echo a#''\"$" + VAR + "\"''");
    }

    @Test
    void placeholdersInOneQuotedRegionComposeOneWord() {
        assertThat(substitute("curl \"https://api/UTCP_ARG_x_UTCP_END/UTCP_ARG_y_UTCP_END\""))
                .isEqualTo("curl \"https://api/${" + VAR + "}/${__UTCP_ARG_n0_y}\"");
    }

    @Test
    void placeholderNameMayContainUnderscores() {
        ArgumentBindings bindings = bindings(Map.of("target_dir", "d"));
        assertThat(dialect.substitute("cd UTCP_ARG_target_dir_UTCP_END", bindings))
                .isEqualTo("cd \"$__UTCP_ARG_n0_target_dir\"");
        assertThat(bindings.environment()).containsExactly(Map.entry("__UTCP_ARG_n0_target_dir", "d"));
    }

    @Test
    void attackerBytesNeverAppearInTheScript() {
        String payload = "\"; rm -rf / ; echo '$(whoami)`id`";
        ArgumentBindings bindings = bindings(Map.of("x", payload));
        ShellScript script = dialect.buildScript(List.of(CommandStep.of("echo UTCP_ARG_x_UTCP_END"),
                CommandStep.of("echo \"UTCP_ARG_x_UTCP_END\""), CommandStep.of("echo 'UTCP_ARG_x_UTCP_END'")),
                bindings);
        assertThat(script.text()).doesNotContain(payload).doesNotContain("rm -rf");
        assertThat(script.argumentEnvironment()).containsEntry(VAR, payload);
    }

    @Test
    void missingArgumentIsRejected() {
        assertThatThrownBy(() -> substitute("echo UTCP_ARG_missing_UTCP_END"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing argument 'missing' for placeholder UTCP_ARG_missing_UTCP_END");
    }

    @Test
    void argumentValuesAreConvertedToText() {
        Map<String, Object> args = new HashMap<>();
        args.put("n", 3);
        args.put("d", new java.math.BigDecimal("1E+3"));
        args.put("b", true);
        args.put("o", Map.of("k", List.of(1)));
        args.put("z", null);
        ArgumentBindings bindings = bindings(args);
        dialect.substitute("UTCP_ARG_n_UTCP_END UTCP_ARG_d_UTCP_END UTCP_ARG_b_UTCP_END UTCP_ARG_o_UTCP_END "
                + "UTCP_ARG_z_UTCP_END", bindings);
        assertThat(bindings.environment()).containsEntry("__UTCP_ARG_n0_n", "3")
                .containsEntry("__UTCP_ARG_n0_d", "1000")
                .containsEntry("__UTCP_ARG_n0_b", "true")
                .containsEntry("__UTCP_ARG_n0_o", "{\"k\":[1]}")
                .containsEntry("__UTCP_ARG_n0_z", "");
    }

    @Test
    void listArgumentValueIsConvertedToJson() {
        ArgumentBindings bindings = bindings(Map.of("l", List.of(1, "a")));
        dialect.substitute("UTCP_ARG_l_UTCP_END", bindings);
        assertThat(bindings.environment()).containsEntry("__UTCP_ARG_n0_l", "[1,\"a\"]");
    }

    @Test
    void argumentWithNulCharacterIsRejected() {
        ArgumentBindings bindings = bindings(Map.of("x", "a\0b"));
        assertThatThrownBy(() -> dialect.substitute("echo UTCP_ARG_x_UTCP_END", bindings))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nonceChangesBetweenBindings() {
        ArgumentBindings first = new ArgumentBindings(Map.of(), JacksonJsonCodec.create());
        ArgumentBindings second = new ArgumentBindings(Map.of(), JacksonJsonCodec.create());
        assertThat(first.nonce()).hasSize(16).isNotEqualTo(second.nonce());
    }

    @Test
    void scriptStoresOutputsStopsOnFailureAndPrintsAppendedSteps() {
        ShellScript script = dialect.buildScript(List.of(CommandStep.of("cd /"), new CommandStep("pwd", true),
                new CommandStep("ls", false)), bindings(Map.of()));
        assertThat(script.outputFileVariable()).isEqualTo("__UTCP_OUT_n0");
        assertThat(script.text()).contains("CMD_0_OUTPUT=$(<\"${__UTCP_OUT_n0}\")")
                .contains("if [ \"${__UTCP_STATUS_n0}\" -ne 0 ]; then exit \"${__UTCP_STATUS_n0}\"; fi")
                .contains("printf '%s\\n' \"${CMD_1_OUTPUT}\"")
                .doesNotContain("\"${CMD_0_OUTPUT}\"\n")
                .doesNotContain("\"${CMD_2_OUTPUT}\"");
    }

    @Test
    void commandLinePassesTheScriptAsOneArgumentOfDashC() {
        assertThat(dialect.commandLine("s")).containsExactly("bash", "-c", "s");
    }

    @Test
    void defaultInheritedVariablesIncludePathHomeAndLang() {
        assertThat(dialect.defaultInheritedVariables()).contains("PATH", "HOME", "LANG");
    }

    // Arithmetic contexts (Bash evaluates the value of a variable there as an expression, even when it is quoted)

    @ParameterizedTest
    @ValueSource(strings = {"echo $((UTCP_ARG_x_UTCP_END + 1))", "echo \"$(( \"UTCP_ARG_x_UTCP_END\" ))\"",
            "echo $(( (1 + UTCP_ARG_x_UTCP_END) ))", "echo $(( $(echo UTCP_ARG_x_UTCP_END) ))",
            "(( UTCP_ARG_x_UTCP_END > 0 ))", "if ((\"UTCP_ARG_x_UTCP_END\")); then :; fi",
            "for ((i = 0; i < UTCP_ARG_x_UTCP_END; i++)); do :; done", "[[ \"UTCP_ARG_x_UTCP_END\" -eq 1 ]]",
            "[[ -n 'UTCP_ARG_x_UTCP_END' ]]", "let n=UTCP_ARG_x_UTCP_END", "let \"n = UTCP_ARG_x_UTCP_END\"",
            "let\tm=1 n=UTCP_ARG_x_UTCP_END", "x=1; let n=UTCP_ARG_x_UTCP_END",
            "echo `let n=UTCP_ARG_x_UTCP_END`", "echo $[UTCP_ARG_x_UTCP_END + 1]",
            "echo \"$[ \"UTCP_ARG_x_UTCP_END\" ]\"", "echo $[ $(echo UTCP_ARG_x_UTCP_END) ]",
            "echo ${a[UTCP_ARG_x_UTCP_END]}", "echo \"${a[\"UTCP_ARG_x_UTCP_END\"]}\"",
            "echo ${#a[UTCP_ARG_x_UTCP_END]}",
            "echo ${a[ b[1] + UTCP_ARG_x_UTCP_END ]}", "echo ${a[$(echo UTCP_ARG_x_UTCP_END)]}",
            "a[UTCP_ARG_x_UTCP_END]=1", "a[\"UTCP_ARG_x_UTCP_END\"]+=1", "x=1; a[UTCP_ARG_x_UTCP_END]=2",
            "a1[UTCP_ARG_x_UTCP_END]=1", "let n=(1 + 2)*UTCP_ARG_x_UTCP_END"})
    void placeholderInArithmeticContextIsRejected(String command) {
        assertThatThrownBy(() -> substitute(command))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("Placeholder UTCP_ARG_x_UTCP_END appears inside $((...)), $[...], ((...)),"
                        + " [[...]], an array subscript or the arguments of let");
    }

    @Test
    void placeholderAfterArithmeticExpansionIsAccepted() {
        assertThat(substitute("echo $(( (1 + 2) * 3 )) UTCP_ARG_x_UTCP_END"))
                .isEqualTo("echo $(( (1 + 2) * 3 )) \"$" + VAR + "\"");
    }

    @Test
    void placeholderAfterArithmeticCommandIsAccepted() {
        assertThat(substitute("(( 1 > 0 )) && echo UTCP_ARG_x_UTCP_END"))
                .isEqualTo("(( 1 > 0 )) && echo \"$" + VAR + "\"");
    }

    @Test
    void placeholderAfterConditionalCommandIsAccepted() {
        assertThat(substitute("[[ -n a ]] && echo \"UTCP_ARG_x_UTCP_END\""))
                .isEqualTo("[[ -n a ]] && echo \"${" + VAR + "}\"");
    }

    @Test
    void placeholderAfterTheSemicolonThatEndsLetIsAccepted() {
        assertThat(substitute("let n=1; echo UTCP_ARG_x_UTCP_END")).isEqualTo("let n=1; echo \"$" + VAR + "\"");
    }

    @Test
    void placeholderAfterTheParenthesisThatEndsLetInACommandSubstitutionIsAccepted() {
        assertThat(substitute("echo \"$(let n=1) UTCP_ARG_x_UTCP_END\""))
                .isEqualTo("echo \"$(let n=1) ${" + VAR + "}\"");
    }

    @Test
    void placeholderAfterTheBacktickThatEndsLetIsAccepted() {
        assertThat(substitute("echo `let n=1` UTCP_ARG_x_UTCP_END")).isEqualTo("echo `let n=1` \"$" + VAR + "\"");
    }

    @Test
    void wordThatOnlyStartsWithLetIsNotLet() {
        assertThat(substitute("echo letter UTCP_ARG_x_UTCP_END")).isEqualTo("echo letter \"$" + VAR + "\"");
    }

    @Test
    void doubleBracketInsideAWordIsNotAConditionalCommand() {
        assertThat(substitute("echo 1[[ UTCP_ARG_x_UTCP_END")).isEqualTo("echo 1[[ \"$" + VAR + "\"");
    }

    @Test
    void placeholderAfterLegacyArithmeticExpansionIsAccepted() {
        assertThat(substitute("echo $[ (1 + 2) * 3 ] UTCP_ARG_x_UTCP_END"))
                .isEqualTo("echo $[ (1 + 2) * 3 ] \"$" + VAR + "\"");
    }

    @Test
    void placeholderAfterASubscriptInDoubleQuotesIsAccepted() {
        assertThat(substitute("echo \"${a[ b[1] ]} UTCP_ARG_x_UTCP_END\""))
                .isEqualTo("echo \"${a[ b[1] ]} ${" + VAR + "}\"");
    }

    @Test
    void placeholderAfterAnAssignmentWithASubscriptIsAccepted() {
        assertThat(substitute("a[1]=x; echo UTCP_ARG_x_UTCP_END")).isEqualTo("a[1]=x; echo \"$" + VAR + "\"");
    }

    @Test
    void placeholderInAParameterExpansionWithoutSubscriptIsAccepted() {
        assertThat(substitute("echo \"${HOME}/UTCP_ARG_x_UTCP_END\"")).isEqualTo("echo \"${HOME}/${" + VAR + "}\"");
    }

    // A word that starts with a name followed by [ counts as a subscript even when Bash reads it as a glob.
    @Test
    void placeholderInsideAGlobThatStartsWithANameIsRejected() {
        assertThatThrownBy(() -> substitute("ls file[UTCP_ARG_x_UTCP_END]"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void bracketAfterAVariableIsNotASubscript() {
        assertThat(substitute("echo $a[UTCP_ARG_x_UTCP_END]")).isEqualTo("echo $a[\"$" + VAR + "\"]");
    }

    // Bash reads $((cmd) ) as a command substitution holding a subshell, not as arithmetic.
    @Test
    void dollarDoubleParenthesisClosedByOneParenthesisIsACommandSubstitution() {
        assertThat(substitute("echo \"$((cd /; ls) ; echo UTCP_ARG_x_UTCP_END)\""))
                .isEqualTo("echo \"$((cd /; ls) ; echo \"$" + VAR + "\")\"");
    }

    // Bash reads ((cmd) ) as two nested subshells.
    @Test
    void doubleParenthesisClosedByOneParenthesisIsANestedSubshell() {
        assertThat(substitute("((cd /; ls); echo UTCP_ARG_x_UTCP_END) 'UTCP_ARG_x_UTCP_END'"))
                .isEqualTo("((cd /; ls); echo \"$" + VAR + "\") ''\"$" + VAR + "\"''");
    }

    @Test
    void commentAtTheStartOfTheCommandIsSkipped() {
        assertThat(substitute("# don't\necho UTCP_ARG_x_UTCP_END")).isEqualTo("# don't\necho \"$" + VAR + "\"");
    }

    @Test
    void parameterExpansionOpenedAtTheEndOfTheCommandIsCopied() {
        assertThat(substitute("echo UTCP_ARG_x_UTCP_END ${")).isEqualTo("echo \"$" + VAR + "\" ${");
    }

    @Test
    void letAtTheEndOfTheCommandIsCopied() {
        assertThat(substitute("echo UTCP_ARG_x_UTCP_END; let")).isEqualTo("echo \"$" + VAR + "\"; let");
    }

    @Test
    void closingParenthesisOfACasePatternKeepsTheContext() {
        assertThat(substitute("case a in a) echo UTCP_ARG_x_UTCP_END;; esac"))
                .isEqualTo("case a in a) echo \"$" + VAR + "\";; esac");
    }

    @Test
    void unmatchedClosingBracketKeepsTheContext() {
        assertThat(substitute("echo ] UTCP_ARG_x_UTCP_END")).isEqualTo("echo ] \"$" + VAR + "\"");
    }
}
