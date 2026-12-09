package io.nncdevel.utcp.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.List;
import java.util.Optional;
import java.util.function.BiPredicate;

/**
 * Rules that keep instances shared between calls, threads, or clients free of unintended state.
 *
 * <p>
 * A shared instance is stateless as a rule. A field that intentionally holds shared state carries an exception
 * annotation whose {@code reason} explains why the state is shared and how concurrent access stays safe. The three
 * decisions are separate rules: non-final fields, fields of a shared-state candidate type, and blank reasons.
 *
 * <p>
 * Target classes are those assignable to one of {@link #sharedTypeNames()} and hand-written singletons: classes that
 * hold a static field of their own type and do not declare {@code equals(Object)}. Value types (records, and classes
 * with value equality such as a schema with a shared empty constant) also keep constant instances in static fields, but
 * their equality marks them as values rather than services, so they are not targets. Fields declared by the class,
 * static fields, and fields inherited from project superclasses are inspected; compiler-generated fields and fields
 * declared by JDK classes are not, because they cannot carry the exception.
 *
 * @param exceptionAnnotationName the fully qualified name of the per-field exception annotation; it must declare a
 *     {@code String reason()} and may have class retention, because the rules read the class file
 * @param sharedTypeNames the fully qualified names of the types whose implementations are shared instances
 * @param candidateTypeNames the fully qualified names of the types that hold state even in a final field; subtypes
 *     count as well, and arrays always count
 */
public record SharedStateRules(String exceptionAnnotationName, List<String> sharedTypeNames,
        List<String> candidateTypeNames) {

    /**
     * The shared-state candidate types that apply to every project: collections, maps, queues, thread-locals, atomics,
     * locks, and the common cache types. Arrays are always candidates and are not listed.
     */
    public static final List<String> DEFAULT_CANDIDATE_TYPE_NAMES = List.of("java.util.Collection", "java.util.Map",
            "java.util.Queue", "java.util.Deque", "java.lang.ThreadLocal", "java.util.concurrent.atomic..",
            "java.util.concurrent.locks..", "com.github.benmanes.caffeine.cache.Cache",
            "com.google.common.cache.Cache");

    private static final List<String> NOT_INSPECTED_OWNER_PACKAGES = List.of("java", "javax", "jdk");

    /**
     * Initializes the rules and copies the name lists. A name that ends in {@code ..} stands for every type in that
     * package and its subpackages.
     *
     * @param exceptionAnnotationName the fully qualified name of the exception annotation
     * @param sharedTypeNames the fully qualified names of the shared types
     * @param candidateTypeNames the fully qualified names, or package patterns, of the candidate types
     */
    public SharedStateRules {
        sharedTypeNames = List.copyOf(sharedTypeNames);
        candidateTypeNames = List.copyOf(candidateTypeNames);
    }

    /**
     * Returns the rule that rejects non-final fields on shared instances without the exception annotation.
     *
     * @return the rule
     */
    public ArchRule nonFinalFieldsHaveException() {
        return classes().that(areSharedInstances())
                .should(haveOnlyFieldsThat("non-final fields carry @" + simpleName(exceptionAnnotationName),
                        (field, annotated) -> annotated || field.getModifiers().contains(JavaModifier.FINAL),
                        "is not final", "make the field final and set it through the constructor, or make a value "
                                + "that depends on one call a local variable"))
                .because("shared instances are stateless unless a field documents why it shares state")
                .allowEmptyShould(true);
    }

    /**
     * Returns the rule that rejects fields of a shared-state candidate type on shared instances without the exception
     * annotation, even when the field is final.
     *
     * @return the rule
     */
    public ArchRule candidateTypeFieldsHaveException() {
        return classes().that(areSharedInstances())
                .should(haveOnlyFieldsThat("fields of a shared-state candidate type carry @"
                        + simpleName(exceptionAnnotationName),
                        (field, annotated) -> annotated || !isCandidateType(field.getRawType()),
                        "has the shared-state candidate type %s",
                        "keep per-call data in local variables, or document the shared state"))
                .because("a final reference to a collection, array, atomic, lock, or cache still shares mutable state")
                .allowEmptyShould(true);
    }

    /**
     * Returns the rule that rejects an exception annotation whose {@code reason} is empty or only whitespace.
     *
     * @return the rule
     */
    public ArchRule exceptionReasonsAreNotBlank() {
        return fields().that()
                .areAnnotatedWith(exceptionAnnotationName)
                .should(haveNonBlankReason())
                .because("an exception is accepted only with the reason the state is shared and how it stays safe")
                .allowEmptyShould(true);
    }

    /**
     * Tests if a type holds state even when the field that refers to it is final.
     *
     * @param type the field type
     * @return {@code true} if the type is an array or assignable to one of {@link #candidateTypeNames()}
     */
    public boolean isCandidateType(JavaClass type) {
        return isCandidateType(type, candidateTypeNames);
    }

    /**
     * Tests if a type is an array or assignable to one of the given candidate types.
     *
     * @param type the field type
     * @param candidateTypeNames fully qualified type names, or package patterns ending in {@code ..}
     * @return {@code true} if the type is a candidate
     */
    static boolean isCandidateType(JavaClass type, List<String> candidateTypeNames) {
        if (type.isArray()) {
            return true;
        }
        for (String name : candidateTypeNames) {
            if (matchesCandidate(type, name)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesCandidate(JavaClass type, String name) {
        if (!name.endsWith("..")) {
            return type.isAssignableTo(name);
        }
        String pkg = name.substring(0, name.length() - 2);
        return type.getAllClassesSelfIsAssignableTo()
                .stream()
                .anyMatch(c -> UtcpPackages.isInOrUnder(c.getPackageName(), pkg));
    }

    private DescribedPredicate<JavaClass> areSharedInstances() {
        return DescribedPredicate.describe("are shared instances (implementations of " + sharedTypeNames
                + " or singletons holding a static field of their own type without value equality)",
                c -> !c.isInterface() && (sharedTypeNames.stream().anyMatch(c::isAssignableTo) || isSingleton(c)));
    }

    private static boolean isSingleton(JavaClass javaClass) {
        boolean holdsOwnInstance = javaClass.getFields()
                .stream()
                .anyMatch(f -> f.getModifiers().contains(JavaModifier.STATIC) && f.getRawType().equals(javaClass));
        return holdsOwnInstance && javaClass.tryGetMethod("equals", Object.class).isEmpty();
    }

    private ArchCondition<JavaClass> haveOnlyFieldsThat(String description, BiPredicate<JavaField, Boolean> allowed,
            String violation, String fix) {
        return new ArchCondition<>(description) {
            @Override
            public void check(JavaClass item, ConditionEvents events) {
                for (JavaField field : item.getAllFields()) {
                    if (!isInspected(field)) {
                        continue;
                    }
                    boolean annotated = field.isAnnotatedWith(exceptionAnnotationName);
                    if (!allowed.test(field, annotated)) {
                        String reason = String.format(violation, field.getRawType().getName());
                        events.add(SimpleConditionEvent.violated(field, String.format(
                                "Shared instance %s: field %s %s. Fix: %s; for intended shared state, annotate the "
                                        + "field with @%s and a concrete reason.",
                                item.getFullName(), field.getFullName(), reason, fix, exceptionAnnotationName)));
                    }
                }
            }
        };
    }

    private ArchCondition<JavaField> haveNonBlankReason() {
        return new ArchCondition<>("have a non-blank reason") {
            @Override
            public void check(JavaField field, ConditionEvents events) {
                Optional<Object> reason = field.getAnnotationOfType(exceptionAnnotationName).get("reason");
                if (reason.isEmpty() || reason.get().toString().isBlank()) {
                    events.add(SimpleConditionEvent.violated(field, String.format(
                            "Field %s of %s has @%s with a blank reason. Fix: state why the state is shared, how "
                                    + "concurrent access stays safe, and how user or tenant data is isolated.",
                            field.getName(), field.getOwner().getFullName(), exceptionAnnotationName)));
                }
            }
        };
    }

    private static boolean isInspected(JavaField field) {
        String ownerPackage = field.getOwner().getPackageName();
        return !field.getModifiers().contains(JavaModifier.SYNTHETIC)
                && NOT_INSPECTED_OWNER_PACKAGES.stream().noneMatch(p -> UtcpPackages.isInOrUnder(ownerPackage, p));
    }

    private static String simpleName(String fullyQualifiedName) {
        return fullyQualifiedName.substring(fullyQualifiedName.lastIndexOf('.') + 1);
    }
}
