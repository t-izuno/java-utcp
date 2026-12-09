package io.nncdevel.utcp.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;
import io.nncdevel.utcp.architecture.fixture.shared.SharedStateFixtures;
import java.util.List;
import org.junit.jupiter.api.Test;

class SharedStateRulesTest {

    private static final String FIXTURES = "io.nncdevel.utcp.architecture.fixture.shared.";

    private static final SharedStateRules RULES = new SharedStateRules(FIXTURES + "Exempt",
            List.of(FIXTURES + "SharedService"), List.of(java.util.Collection.class.getName(),
                    java.util.Map.class.getName(), java.util.Queue.class.getName(), java.util.Deque.class.getName(),
                    ThreadLocal.class.getName(), "java.util.concurrent.atomic..", "java.util.concurrent.locks..",
                    FIXTURES + "FixtureCache"));

    private static EvaluationResult evaluate(ArchRule rule, Class<?>... classes) {
        JavaClasses imported = new ClassFileImporter().importClasses(classes);
        return rule.evaluate(imported);
    }

    @Test
    void rejects_non_final_instance_field_and_names_class_field_and_fix() {
        EvaluationResult result = evaluate(RULES.nonFinalFieldsHaveException(),
                SharedStateFixtures.NonFinalInstanceField.class);

        assertThat(result.hasViolation()).isTrue();
        assertThat(result.getFailureReport().getDetails()).singleElement()
                .asString()
                .contains(SharedStateFixtures.NonFinalInstanceField.class.getName())
                .contains("requestCount")
                .contains("is not final")
                .contains("Fix:");
    }

    @Test
    void rejects_non_final_static_field() {
        EvaluationResult result = evaluate(RULES.nonFinalFieldsHaveException(),
                SharedStateFixtures.NonFinalStaticField.class);

        assertThat(result.getFailureReport().getDetails()).singleElement().asString().contains("instances");
    }

    @Test
    void rejects_inherited_non_final_field() {
        EvaluationResult result = evaluate(RULES.nonFinalFieldsHaveException(),
                SharedStateFixtures.InheritsNonFinalField.class, SharedStateFixtures.MutableBase.class);

        assertThat(result.getFailureReport().getDetails()).singleElement()
                .asString()
                .contains(SharedStateFixtures.InheritsNonFinalField.class.getName())
                .contains("lastUser");
    }

    @Test
    void rejects_final_map_collection_atomic_and_cache_without_exception() {
        EvaluationResult result = evaluate(RULES.candidateTypeFieldsHaveException(),
                SharedStateFixtures.FinalMap.class, SharedStateFixtures.FinalCollection.class,
                SharedStateFixtures.FinalAtomicLong.class, SharedStateFixtures.FinalCache.class);

        assertThat(result.getFailureReport().getDetails()).hasSize(4)
                .anySatisfy(d -> assertThat(d).contains("byUser").contains("java.util.Map"))
                .anySatisfy(d -> assertThat(d).contains("seen").contains("java.util.Collection"))
                .anySatisfy(d -> assertThat(d).contains("counter").contains("AtomicLong"))
                .anySatisfy(d -> assertThat(d).contains("cache").contains("FixtureCache"));
    }

    @Test
    void rejects_final_array_queue_deque_thread_local_and_lock_without_exception() {
        EvaluationResult result = evaluate(RULES.candidateTypeFieldsHaveException(),
                SharedStateFixtures.FinalArray.class, SharedStateFixtures.FinalQueue.class,
                SharedStateFixtures.FinalDeque.class, SharedStateFixtures.FinalThreadLocal.class,
                SharedStateFixtures.FinalLock.class);

        assertThat(result.getFailureReport().getDetails()).hasSize(5)
                .anySatisfy(d -> assertThat(d).contains("lastArgs"))
                .anySatisfy(d -> assertThat(d).contains("pending"))
                .anySatisfy(d -> assertThat(d).contains("history"))
                .anySatisfy(d -> assertThat(d).contains("currentUser"))
                .anySatisfy(d -> assertThat(d).contains("lock"));
    }

    @Test
    void rejects_empty_and_whitespace_reasons() {
        EvaluationResult result = evaluate(RULES.exceptionReasonsAreNotBlank(), SharedStateFixtures.EmptyReason.class,
                SharedStateFixtures.BlankReason.class);

        assertThat(result.getFailureReport().getDetails()).hasSize(2)
                .anySatisfy(d -> assertThat(d).contains(SharedStateFixtures.EmptyReason.class.getName()))
                .anySatisfy(d -> assertThat(d).contains(SharedStateFixtures.BlankReason.class.getName()));
    }

    @Test
    void accepts_final_dependency_constants_and_exceptions_with_reason() {
        Class<?>[] allowed = {SharedStateFixtures.FinalDependency.class, SharedStateFixtures.StaticConstants.class,
                SharedStateFixtures.ExemptWithReason.class};

        assertThat(evaluate(RULES.nonFinalFieldsHaveException(), allowed).hasViolation()).isFalse();
        assertThat(evaluate(RULES.candidateTypeFieldsHaveException(), allowed).hasViolation()).isFalse();
        assertThat(evaluate(RULES.exceptionReasonsAreNotBlank(), allowed).hasViolation()).isFalse();
    }

    @Test
    void treats_hand_written_singleton_as_shared_instance() {
        EvaluationResult result = evaluate(RULES.nonFinalFieldsHaveException(),
                SharedStateFixtures.ManualSingleton.class);

        assertThat(result.getFailureReport().getDetails()).singleElement().asString().contains("counter");
    }

    @Test
    void ignores_objects_created_per_call() {
        Class<?> perCall = SharedStateFixtures.PerCallObject.class;

        assertThat(evaluate(RULES.nonFinalFieldsHaveException(), perCall).hasViolation()).isFalse();
        assertThat(evaluate(RULES.candidateTypeFieldsHaveException(), perCall).hasViolation()).isFalse();
    }

    @Test
    void ignores_compiler_generated_constants_array_of_enum_singleton() {
        EvaluationResult result = evaluate(RULES.candidateTypeFieldsHaveException(),
                SharedStateFixtures.EnumSingleton.class);

        assertThat(result.hasViolation()).isFalse();
    }

    @Test
    void ignores_non_final_field_inherited_from_a_jdk_class() {
        EvaluationResult result = evaluate(RULES.nonFinalFieldsHaveException(),
                SharedStateFixtures.ExtendsJdkClass.class);

        assertThat(result.hasViolation()).isFalse();
    }

    @Test
    void rejects_exception_annotation_that_declares_no_reason() {
        SharedStateRules rules = new SharedStateRules(FIXTURES + "ExemptWithoutReason", List.of(FIXTURES
                + "SharedService"), List.of(java.util.Map.class.getName()));

        EvaluationResult result = evaluate(rules.exceptionReasonsAreNotBlank(),
                SharedStateFixtures.ExemptWithoutReasonElement.class);

        assertThat(result.getFailureReport().getDetails()).singleElement().asString().contains("blank reason");
    }

    @Test
    void ignores_value_type_with_constant_instance() {
        EvaluationResult result = evaluate(RULES.candidateTypeFieldsHaveException(),
                SharedStateFixtures.ValueWithConstant.class);

        assertThat(result.hasViolation()).isFalse();
    }
}
