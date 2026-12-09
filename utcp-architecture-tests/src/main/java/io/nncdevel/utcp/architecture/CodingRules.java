package io.nncdevel.utcp.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.AccessTarget.CodeUnitAccessTarget;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import com.tngtech.archunit.core.domain.JavaConstructor;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.library.GeneralCodingRules;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * General coding rules: logging goes through SLF4J, dates use {@code java.time}, and {@code *Helper} and {@code *Utils}
 * classes keep the structure their names promise.
 */
public final class CodingRules {

    /**
     * Forbids {@code System.out} and {@code System.err} outside utcp-examples; library output goes through the logger,
     * while the examples are console programs.
     */
    public static final ArchRule NO_STANDARD_STREAMS = noClasses().that()
            .resideOutsideOfPackage(UtcpPackages.EXAMPLES + "..")
            .should(GeneralCodingRules.ACCESS_STANDARD_STREAMS)
            .because("library output stays structured and leveled through the logger")
            .allowEmptyShould(true);

    /**
     * Forbids {@code java.util.logging}, so that logging has one backend and one configuration.
     *
     * <p>
     * ArchUnit's {@code GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING} reports only field writes to
     * {@code java.util.logging} classes, so a call such as {@code Logger.getLogger(...).info(...)} passes it; this rule
     * rejects any dependency instead.
     */
    public static final ArchRule NO_JAVA_UTIL_LOGGING = noClasses().should()
            .dependOnClassesThat()
            .resideInAPackage("java.util.logging..")
            .because("logging has one backend (SLF4J) and one configuration");

    /**
     * Forbids Joda-Time, so that the code keeps one date-time model ({@code java.time}). Like
     * {@link #NO_JAVA_UTIL_LOGGING}, it rejects any dependency rather than only field writes.
     */
    public static final ArchRule NO_JODA_TIME = noClasses().should()
            .dependOnClassesThat()
            .resideInAPackage("org.joda.time..")
            .because("java.time is the one date-time model");

    /**
     * Forbids regular expressions in production code, because tests and coverage cannot show that a pattern is right.
     * It rejects any dependency on {@code java.util.regex} and every call or method reference to a JDK method that
     * takes a pattern as a string: {@code String#matches}, {@code #replaceAll}, {@code #replaceFirst}, {@code #split},
     * and the {@code String} overloads of {@code Scanner#useDelimiter}, {@code #findInLine},
     * {@code #findWithinHorizon}, {@code #hasNext}, {@code #next}, and {@code #skip}. Methods of the same name on other
     * owners, such as {@code Map#replaceAll}, take no pattern and are allowed.
     */
    public static final ArchRule NO_REGULAR_EXPRESSIONS = noClasses().should()
            .dependOnClassesThat()
            .resideInAPackage("java.util.regex..")
            .orShould(callRegexMethods())
            .because("the correctness of a regular expression cannot be verified by tests or coverage");

    /**
     * Requires logger fields to be {@code private static final}: one logger per class, neither exposed nor reassigned.
     */
    public static final ArchRule LOGGERS_ARE_PRIVATE_STATIC_FINAL = fields().that()
            .haveRawType("org.slf4j.Logger")
            .or()
            .haveRawType("java.lang.System$Logger")
            .or()
            .haveRawType("java.util.logging.Logger")
            .should()
            .bePrivate()
            .andShould()
            .beStatic()
            .andShould()
            .beFinal()
            .because("a logger is one stateless object per class")
            .allowEmptyShould(true);

    /** Requires a {@code *Helper} to sit in the same package as the class it helps (its name without the suffix). */
    public static final ArchRule HELPERS_HAVE_A_CORRESPONDING_CLASS = classes().that()
            .haveSimpleNameEndingWith("Helper")
            .should(haveACorrespondingClassInTheSamePackage())
            .because("a helper serves one class and lives next to it")
            .allowEmptyShould(true);

    /** Requires a {@code *Utils} class to be final. */
    public static final ArchRule UTILS_ARE_FINAL = classes().that()
            .haveSimpleNameEndingWith("Utils")
            .should()
            .haveModifier(JavaModifier.FINAL)
            .because("a utility class is not meant to be extended")
            .allowEmptyShould(true);

    /** Requires every method that a {@code *Utils} class declares to be static. */
    public static final ArchRule UTILS_HAVE_ONLY_STATIC_METHODS = classes().that()
            .haveSimpleNameEndingWith("Utils")
            .should(declareOnlyStaticMethods())
            .because("a utility class offers functions, not objects")
            .allowEmptyShould(true);

    /** Forbids instance fields and mutable static state in {@code *Utils} classes; immutable constants are allowed. */
    public static final ArchRule UTILS_HAVE_NO_STATE = classes().that()
            .haveSimpleNameEndingWith("Utils")
            .should(holdNoState())
            .because("a utility class holds no state")
            .allowEmptyShould(true);

    /**
     * Requires {@code *Utils} classes to declare only private constructors; an implicit default constructor is not
     * private and is caught as well.
     */
    public static final ArchRule UTILS_HAVE_ONLY_PRIVATE_CONSTRUCTORS = classes().that()
            .haveSimpleNameEndingWith("Utils")
            .should(haveOnlyPrivateConstructors())
            .because("normal code must not instantiate a utility class")
            .allowEmptyShould(true);

    private CodingRules() {
    }

    private static final Set<String> STRING_REGEX_METHODS = Set.of("matches", "replaceAll", "replaceFirst", "split");

    private static final Set<String> SCANNER_REGEX_METHODS = Set.of("useDelimiter", "findInLine", "findWithinHorizon",
            "hasNext", "next", "skip");

    private static ArchCondition<JavaClass> callRegexMethods() {
        return new ArchCondition<>("call JDK methods that take a regular expression as a string") {
            @Override
            public void check(JavaClass item, ConditionEvents events) {
                List<JavaCodeUnitAccess<?>> accesses = new ArrayList<>(item.getMethodCallsFromSelf());
                accesses.addAll(item.getMethodReferencesFromSelf());
                for (JavaCodeUnitAccess<?> access : accesses) {
                    if (takesRegex(access.getTarget())) {
                        events.add(SimpleConditionEvent.satisfied(access, access.getDescription()
                                + " takes a regular expression. Fix: use String#replace, indexOf, or a character loop."));
                    }
                }
            }
        };
    }

    private static boolean takesRegex(CodeUnitAccessTarget target) {
        String owner = target.getOwner().getName();
        List<JavaClass> parameters = target.getRawParameterTypes();
        if (owner.equals("java.lang.String")) {
            return STRING_REGEX_METHODS.contains(target.getName());
        }
        return owner.equals("java.util.Scanner") && SCANNER_REGEX_METHODS.contains(target.getName())
                && !parameters.isEmpty() && parameters.get(0).getName().equals("java.lang.String");
    }

    private static ArchCondition<JavaClass> haveACorrespondingClassInTheSamePackage() {
        return new ArchCondition<>("have a corresponding class without the Helper suffix in the same package") {
            @Override
            public void check(JavaClass item, ConditionEvents events) {
                String helped = item.getSimpleName().substring(0, item.getSimpleName().length() - "Helper".length());
                boolean found = item.getPackage().getClasses().stream().anyMatch(c -> c.getSimpleName().equals(helped));
                if (!found) {
                    events.add(SimpleConditionEvent.violated(item, String.format(
                            "%s has no class %s in package %s. Fix: move the helper next to the class it helps, or "
                                    + "rename it after its role.",
                            item.getFullName(), helped, item.getPackageName())));
                }
            }
        };
    }

    private static ArchCondition<JavaClass> declareOnlyStaticMethods() {
        return new ArchCondition<>("declare only static methods") {
            @Override
            public void check(JavaClass item, ConditionEvents events) {
                for (JavaMethod method : item.getMethods()) {
                    if (!method.getModifiers().contains(JavaModifier.STATIC)) {
                        events.add(SimpleConditionEvent.violated(method,
                                method.getFullName() + " is not static. Fix: make it static or move it to a class "
                                        + "that owns the data it works on."));
                    }
                }
            }
        };
    }

    private static ArchCondition<JavaClass> holdNoState() {
        return new ArchCondition<>("hold no instance fields and no mutable static state") {
            @Override
            public void check(JavaClass item, ConditionEvents events) {
                for (JavaField field : item.getFields()) {
                    if (field.getModifiers().contains(JavaModifier.SYNTHETIC)) {
                        continue;
                    }
                    if (!field.getModifiers().contains(JavaModifier.STATIC)) {
                        events.add(SimpleConditionEvent.violated(field,
                                field.getFullName() + " is an instance field. Fix: pass the value as a parameter."));
                    } else if (!field.getModifiers().contains(JavaModifier.FINAL)
                            || SharedStateRules.isCandidateType(field.getRawType(),
                                    SharedStateRules.DEFAULT_CANDIDATE_TYPE_NAMES)) {
                        events.add(SimpleConditionEvent.violated(field, field.getFullName()
                                + " is mutable static state. Fix: make it a static final constant of an immutable "
                                + "type, or move the state to an object that owns it."));
                    }
                }
            }
        };
    }

    private static ArchCondition<JavaClass> haveOnlyPrivateConstructors() {
        return new ArchCondition<>("have only private constructors") {
            @Override
            public void check(JavaClass item, ConditionEvents events) {
                for (JavaConstructor constructor : item.getConstructors()) {
                    if (!constructor.getModifiers().contains(JavaModifier.PRIVATE)) {
                        events.add(SimpleConditionEvent.violated(constructor, constructor.getFullName()
                                + " is not private. Fix: declare a private constructor."));
                    }
                }
            }
        };
    }
}
