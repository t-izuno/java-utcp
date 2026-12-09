package io.nncdevel.utcp.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;
import io.nncdevel.utcp.architecture.fixture.coding.LoggingFixtures;
import io.nncdevel.utcp.architecture.fixture.coding.RegexFixtures;
import io.nncdevel.utcp.architecture.fixture.coding.UtilsFixtures;
import io.nncdevel.utcp.examples.fixture.ConsoleExample;
import org.junit.jupiter.api.Test;

class CodingRulesTest {

    private static EvaluationResult evaluate(ArchRule rule, Class<?>... classes) {
        return rule.evaluate(new ClassFileImporter().importClasses(classes));
    }

    private static JavaClasses helperFixtures() {
        return new ClassFileImporter().importPackages("io.nncdevel.utcp.architecture.fixture.coding");
    }

    @Test
    void rejects_helper_without_corresponding_class_or_in_another_package() {
        EvaluationResult result = CodingRules.HELPERS_HAVE_A_CORRESPONDING_CLASS.evaluate(helperFixtures());

        assertThat(result.getFailureReport().getDetails()).hasSize(2)
                .anySatisfy(d -> assertThat(d).contains("OrphanHelper has no class Orphan"))
                .anySatisfy(d -> assertThat(d).contains("other.InvoiceHelper has no class Invoice"));
    }

    @Test
    void accepts_helper_next_to_its_class_even_with_state() {
        EvaluationResult result = CodingRules.HELPERS_HAVE_A_CORRESPONDING_CLASS.evaluate(helperFixtures());

        assertThat(result.getFailureReport().getDetails()).noneSatisfy(d -> assertThat(d).contains("OrderHelper"));
    }

    @Test
    void accepts_final_utils_with_static_methods_constants_and_private_constructor() {
        Class<?> good = UtilsFixtures.GoodUtils.class;

        assertThat(evaluate(CodingRules.UTILS_ARE_FINAL, good).hasViolation()).isFalse();
        assertThat(evaluate(CodingRules.UTILS_HAVE_ONLY_STATIC_METHODS, good).hasViolation()).isFalse();
        assertThat(evaluate(CodingRules.UTILS_HAVE_NO_STATE, good).hasViolation()).isFalse();
        assertThat(evaluate(CodingRules.UTILS_HAVE_ONLY_PRIVATE_CONSTRUCTORS, good).hasViolation()).isFalse();
    }

    @Test
    void accepts_compiler_generated_constants_array_in_enum_utils() {
        EvaluationResult result = evaluate(CodingRules.UTILS_HAVE_NO_STATE, UtilsFixtures.EnumUtils.class);

        assertThat(result.hasViolation()).isFalse();
    }

    @Test
    void rejects_non_final_utils() {
        EvaluationResult result = evaluate(CodingRules.UTILS_ARE_FINAL, UtilsFixtures.NonFinalUtils.class);

        assertThat(result.getFailureReport().getDetails()).singleElement().asString().contains("NonFinalUtils");
    }

    @Test
    void rejects_non_static_method_in_utils() {
        EvaluationResult result = evaluate(CodingRules.UTILS_HAVE_ONLY_STATIC_METHODS,
                UtilsFixtures.NonStaticMethodUtils.class);

        assertThat(result.getFailureReport().getDetails()).singleElement().asString().contains("twice");
    }

    @Test
    void rejects_instance_field_and_mutable_static_state_in_utils() {
        EvaluationResult result = evaluate(CodingRules.UTILS_HAVE_NO_STATE, UtilsFixtures.InstanceFieldUtils.class,
                UtilsFixtures.MutableStaticUtils.class);

        assertThat(result.getFailureReport().getDetails()).hasSize(3)
                .anySatisfy(d -> assertThat(d).contains("base").contains("instance field"))
                .anySatisfy(d -> assertThat(d).contains("calls").contains("mutable static state"))
                .anySatisfy(d -> assertThat(d).contains("SEEN").contains("mutable static state"));
    }

    @Test
    void rejects_public_and_implicit_constructors_in_utils() {
        EvaluationResult result = evaluate(CodingRules.UTILS_HAVE_ONLY_PRIVATE_CONSTRUCTORS,
                UtilsFixtures.PublicConstructorUtils.class, UtilsFixtures.ImplicitConstructorUtils.class);

        assertThat(result.getFailureReport().getDetails()).hasSize(2)
                .anySatisfy(d -> assertThat(d).contains("PublicConstructorUtils"))
                .anySatisfy(d -> assertThat(d).contains("ImplicitConstructorUtils"));
    }

    @Test
    void rejects_exposed_logger_and_accepts_private_static_final_logger() {
        EvaluationResult result = evaluate(CodingRules.LOGGERS_ARE_PRIVATE_STATIC_FINAL,
                LoggingFixtures.ExposedLogger.class, LoggingFixtures.GoodLogger.class);

        assertThat(result.getFailureReport().getDetails()).isNotEmpty()
                .allSatisfy(d -> assertThat(d).contains("ExposedLogger"));
    }

    @Test
    void rejects_standard_streams_outside_examples() {
        EvaluationResult result = evaluate(CodingRules.NO_STANDARD_STREAMS, LoggingFixtures.PrintsToStandardOut.class,
                ConsoleExample.class);

        assertThat(result.getFailureReport().getDetails()).isNotEmpty()
                .allSatisfy(d -> assertThat(d).contains("PrintsToStandardOut"));
    }

    @Test
    void rejects_java_util_logging() {
        EvaluationResult result = evaluate(CodingRules.NO_JAVA_UTIL_LOGGING,
                LoggingFixtures.UsesJavaUtilLogging.class);

        assertThat(result.hasViolation()).isTrue();
    }

    @Test
    void rejects_regex_package_string_regex_methods_method_references_and_scanner_patterns() {
        EvaluationResult result = evaluate(CodingRules.NO_REGULAR_EXPRESSIONS, RegexFixtures.UsesPattern.class,
                RegexFixtures.UsesStringMatches.class, RegexFixtures.UsesStringReplaceAll.class,
                RegexFixtures.UsesStringSplit.class, RegexFixtures.UsesMethodReference.class,
                RegexFixtures.UsesScannerDelimiter.class);

        assertThat(result.getFailureReport().getDetails())
                .anySatisfy(d -> assertThat(d).contains("UsesPattern").contains("java.util.regex.Pattern"))
                .anySatisfy(d -> assertThat(d).contains("UsesStringMatches").contains("String.matches"))
                .anySatisfy(d -> assertThat(d).contains("UsesStringReplaceAll").contains("String.replaceAll"))
                .anySatisfy(d -> assertThat(d).contains("UsesStringReplaceAll").contains("String.replaceFirst"))
                .anySatisfy(d -> assertThat(d).contains("UsesStringSplit").contains("String.split(java.lang.String)"))
                .anySatisfy(
                        d -> assertThat(d).contains("UsesStringSplit").contains("String.split(java.lang.String, int)"))
                .anySatisfy(d -> assertThat(d).contains("UsesMethodReference").contains("String.matches"))
                .anySatisfy(d -> assertThat(d).contains("UsesScannerDelimiter").contains("Scanner.useDelimiter"));
    }

    @Test
    void accepts_scanner_methods_without_a_pattern_argument() {
        EvaluationResult result = evaluate(CodingRules.NO_REGULAR_EXPRESSIONS,
                RegexFixtures.UsesScannerWithoutPattern.class);

        assertThat(result.hasViolation()).isFalse();
    }

    @Test
    void rejects_scanner_pattern_overload_only_for_its_java_util_regex_dependency() {
        EvaluationResult result = evaluate(CodingRules.NO_REGULAR_EXPRESSIONS,
                RegexFixtures.UsesScannerPatternOverload.class);

        assertThat(result.getFailureReport().getDetails()).isNotEmpty()
                .allSatisfy(d -> assertThat(d).contains("java.util.regex.Pattern"))
                .noneSatisfy(d -> assertThat(d).contains("takes a regular expression"));
    }

    @Test
    void accepts_map_and_list_replace_all_string_join_and_replace() {
        EvaluationResult result = evaluate(CodingRules.NO_REGULAR_EXPRESSIONS, RegexFixtures.NoRegex.class);

        assertThat(result.hasViolation()).isFalse();
    }
}
