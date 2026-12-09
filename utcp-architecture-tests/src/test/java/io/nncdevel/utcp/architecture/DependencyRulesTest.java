package io.nncdevel.utcp.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;
import io.nncdevel.utcp.architecture.fixture.cycle.a.CycleA;
import io.nncdevel.utcp.architecture.fixture.cycle.b.CycleB;
import io.nncdevel.utcp.architecture.fixture.jackson.AcceptsJackson;
import io.nncdevel.utcp.architecture.fixture.jackson.ExposesJackson;
import io.nncdevel.utcp.architecture.fixture.jackson.ExposesJacksonAnnotationType;
import io.nncdevel.utcp.architecture.fixture.jackson.ExposesJacksonField;
import io.nncdevel.utcp.architecture.fixture.jackson.HidesJackson;
import io.nncdevel.utcp.architecture.fixture.jackson.ThrowsJackson;
import io.nncdevel.utcp.architecture.fixture.jackson.internal.InternalJackson;
import io.nncdevel.utcp.architecture.fixture.jackson.internal.deeper.DeeperInternalJackson;
import io.nncdevel.utcp.architecture.fixture.jackson.internalized.InternalizedJackson;
import io.nncdevel.utcp.examples.fixture.ExampleUsesHttp;
import io.nncdevel.utcp.http.fixture.HttpTransport;
import io.nncdevel.utcp.http.fixture.HttpUsesEntryPoint;
import io.nncdevel.utcp.http.fixture.HttpUsesExamples;
import io.nncdevel.utcp.http.fixture.HttpUsesHttp;
import io.nncdevel.utcp.http.fixture.HttpUsesImpl;
import io.nncdevel.utcp.http.fixture.HttpUsesMcp;
import io.nncdevel.utcp.impl.fixture.CoreUsesHttp;
import io.nncdevel.utcp.impl.fixture.PlainCore;
import org.junit.jupiter.api.Test;

class DependencyRulesTest {

    private static EvaluationResult evaluate(ArchRule rule, Class<?>... classes) {
        return rule.evaluate(new ClassFileImporter().importClasses(classes));
    }

    @Test
    void rejects_core_depending_on_protocol_module() {
        EvaluationResult result = evaluate(DependencyRules.CORE_DOES_NOT_DEPEND_ON_PROTOCOL_MODULES,
                CoreUsesHttp.class, PlainCore.class);

        assertThat(result.getFailureReport().getDetails()).isNotEmpty()
                .allSatisfy(d -> assertThat(d).contains("CoreUsesHttp").contains("HttpTransport"));
    }

    @Test
    void accepts_examples_depending_on_protocol_module_because_examples_are_not_core() {
        EvaluationResult result = evaluate(DependencyRules.CORE_DOES_NOT_DEPEND_ON_PROTOCOL_MODULES,
                ExampleUsesHttp.class);

        assertThat(result.hasViolation()).isFalse();
    }

    @Test
    void rejects_protocol_module_using_core_impl_or_root_package() {
        EvaluationResult result = evaluate(DependencyRules.PROTOCOL_MODULES_USE_ONLY_CORE_PACKAGES_FOR_PROTOCOLS,
                HttpUsesImpl.class, HttpUsesEntryPoint.class, HttpTransport.class);

        assertThat(result.getFailureReport().getDetails()).isNotEmpty()
                .anySatisfy(d -> assertThat(d).contains("CoreImplDetail"))
                .anySatisfy(d -> assertThat(d).contains("ArchFixtureEntryPoint"))
                .noneSatisfy(d -> assertThat(d).contains("HttpTransport"));
    }

    @Test
    void rejects_protocol_module_using_another_protocol_module_except_openapi() {
        EvaluationResult result = evaluate(DependencyRules.PROTOCOL_MODULES_DO_NOT_DEPEND_ON_EACH_OTHER,
                HttpUsesMcp.class, HttpTransport.class);

        assertThat(result.getFailureReport().getDetails()).isNotEmpty()
                .allSatisfy(d -> assertThat(d).contains("HttpUsesMcp").contains("io.nncdevel.utcp.mcp"));
    }

    @Test
    void accepts_protocol_module_using_its_own_classes() {
        EvaluationResult result = evaluate(DependencyRules.PROTOCOL_MODULES_DO_NOT_DEPEND_ON_EACH_OTHER,
                HttpUsesHttp.class, HttpTransport.class);

        assertThat(result.hasViolation()).isFalse();
    }

    @Test
    void rejects_dependency_on_examples() {
        EvaluationResult result = evaluate(DependencyRules.NOTHING_DEPENDS_ON_EXAMPLES, HttpUsesExamples.class,
                HttpTransport.class);

        assertThat(result.getFailureReport().getDetails()).isNotEmpty()
                .allSatisfy(d -> assertThat(d).contains("HttpUsesExamples"));
    }

    @Test
    void rejects_package_cycle() {
        EvaluationResult result = evaluate(DependencyRules.NO_PACKAGE_CYCLES, CycleA.class, CycleB.class);

        assertThat(result.hasViolation()).isTrue();
    }

    @Test
    void accepts_packages_without_cycle() {
        EvaluationResult result = evaluate(DependencyRules.NO_PACKAGE_CYCLES, CoreUsesHttp.class, PlainCore.class,
                HttpTransport.class);

        assertThat(result.hasViolation()).isFalse();
    }

    @Test
    void rejects_jackson_type_in_public_api_outside_internal_packages() {
        EvaluationResult result = evaluate(DependencyRules.PUBLIC_API_DOES_NOT_EXPOSE_JACKSON, ExposesJackson.class,
                HidesJackson.class, InternalJackson.class);

        assertThat(result.getFailureReport().getDetails()).singleElement()
                .asString()
                .contains("ExposesJackson.parser()")
                .contains("tools.jackson.core.JsonParser");
    }

    @Test
    void rejects_jackson_annotation_type_in_public_api() {
        EvaluationResult result = evaluate(DependencyRules.PUBLIC_API_DOES_NOT_EXPOSE_JACKSON,
                ExposesJacksonAnnotationType.class);

        assertThat(result.getFailureReport().getDetails()).singleElement()
                .asString()
                .contains("ExposesJacksonAnnotationType.inclusion()")
                .contains("com.fasterxml.jackson.annotation.JsonInclude$Include");
    }

    @Test
    void rejects_jackson_exception_in_public_throws_clause() {
        EvaluationResult result = evaluate(DependencyRules.PUBLIC_API_DOES_NOT_EXPOSE_JACKSON, ThrowsJackson.class);

        assertThat(result.getFailureReport().getDetails()).singleElement()
                .asString()
                .contains("ThrowsJackson.read()")
                .contains("tools.jackson.core.JacksonException");
    }

    @Test
    void rejects_jackson_type_in_a_package_whose_name_only_starts_with_internal() {
        EvaluationResult result = evaluate(DependencyRules.PUBLIC_API_DOES_NOT_EXPOSE_JACKSON,
                InternalizedJackson.class);

        assertThat(result.getFailureReport().getDetails()).singleElement().asString().contains(
                "InternalizedJackson.parser()");
    }

    @Test
    void accepts_jackson_type_in_a_subpackage_of_an_internal_package() {
        EvaluationResult result = evaluate(DependencyRules.PUBLIC_API_DOES_NOT_EXPOSE_JACKSON,
                DeeperInternalJackson.class);

        assertThat(result.hasViolation()).isFalse();
    }

    @Test
    void rejects_jackson_type_of_a_public_field() {
        EvaluationResult result = evaluate(DependencyRules.PUBLIC_API_DOES_NOT_EXPOSE_JACKSON,
                ExposesJacksonField.class);

        assertThat(result.getFailureReport().getDetails()).singleElement().asString().contains(
                "ExposesJacksonField.parser").contains("tools.jackson.core.JsonParser");
    }

    @Test
    void rejects_jackson_type_as_type_argument_of_a_public_parameter() {
        EvaluationResult result = evaluate(DependencyRules.PUBLIC_API_DOES_NOT_EXPOSE_JACKSON, AcceptsJackson.class);

        assertThat(result.getFailureReport().getDetails()).singleElement().asString().contains(
                "AcceptsJackson.read(java.util.List)").contains("tools.jackson.core.JsonParser");
    }

    @Test
    void accepts_jackson_type_in_a_public_method_of_a_class_that_is_not_public() throws ClassNotFoundException {
        Class<?> packagePrivate = Class.forName(InternalizedJackson.class.getPackageName().replace(".internalized",
                ".PackagePrivateJackson"));

        EvaluationResult result = evaluate(DependencyRules.PUBLIC_API_DOES_NOT_EXPOSE_JACKSON, packagePrivate);

        assertThat(result.hasViolation()).isFalse();
    }
}
