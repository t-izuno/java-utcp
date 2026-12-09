package io.nncdevel.utcp.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The entry point that checks one module against every architecture rule of java-utcp, without exposing ArchUnit to the
 * caller. A module calls it from a plain JUnit test:
 *
 * <pre>{@code
 * class ArchitectureTest {
 *     @Test
 *     void followsArchitectureRules() {
 *         UtcpArchitecture.check("io.nncdevel.utcp.http");
 *     }
 * }
 * }</pre>
 */
public final class UtcpArchitecture {

    private static final Map<String, ArchRule> RULES = rules();

    private UtcpArchitecture() {
    }

    /**
     * Checks the production classes of a module against every rule. Test classes and the classes of this rules module
     * are not imported.
     *
     * @param rootPackage the root package of the module, such as {@code io.nncdevel.utcp.http}; its subpackages are
     *     checked as well
     * @throws AssertionError if any rule is violated, with every violation listed under the name of its rule
     */
    public static void check(String rootPackage) {
        JavaClasses classes = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
                .withImportOption(new DoNotIncludeArchitectureRules())
                .importPackages(rootPackage);
        check(rootPackage, classes);
    }

    /**
     * Checks imported classes against every rule.
     *
     * @param label the name of what is checked, used in the error message
     * @param classes the classes to check
     * @throws AssertionError if any rule is violated, with every violation listed under the name of its rule
     */
    static void check(String label, JavaClasses classes) {
        if (classes.isEmpty()) {
            throw new AssertionError(label + " has no production classes to check; is the root package right?");
        }
        List<String> failures = new ArrayList<>();
        RULES.forEach((name, rule) -> evaluate(name, rule, classes, failures));
        if (!failures.isEmpty()) {
            throw new AssertionError(String.format("%s violates %d architecture rule(s):%n%n%s", label,
                    failures.size(), String.join(String.format("%n%n"), failures)));
        }
    }

    /**
     * Checks one rule and records its violations. {@link ArchRule#check(JavaClasses)} is used rather than
     * {@code evaluate}, because only {@code check} rejects a rule whose subject is empty unless the rule allows it.
     */
    private static void evaluate(String name, ArchRule rule, JavaClasses classes, List<String> failures) {
        try {
            rule.check(classes);
        } catch (AssertionError e) {
            failures.add(name + System.lineSeparator() + e.getMessage());
        }
    }

    private static Map<String, ArchRule> rules() {
        Map<String, ArchRule> rules = new LinkedHashMap<>();
        rules.put("CORE_DOES_NOT_DEPEND_ON_PROTOCOL_MODULES", DependencyRules.CORE_DOES_NOT_DEPEND_ON_PROTOCOL_MODULES);
        rules.put("PROTOCOL_MODULES_USE_ONLY_CORE_PACKAGES_FOR_PROTOCOLS",
                DependencyRules.PROTOCOL_MODULES_USE_ONLY_CORE_PACKAGES_FOR_PROTOCOLS);
        rules.put("PROTOCOL_MODULES_DO_NOT_DEPEND_ON_EACH_OTHER",
                DependencyRules.PROTOCOL_MODULES_DO_NOT_DEPEND_ON_EACH_OTHER);
        rules.put("NOTHING_DEPENDS_ON_EXAMPLES", DependencyRules.NOTHING_DEPENDS_ON_EXAMPLES);
        rules.put("NO_PACKAGE_CYCLES", DependencyRules.NO_PACKAGE_CYCLES);
        rules.put("PUBLIC_API_DOES_NOT_EXPOSE_JACKSON", DependencyRules.PUBLIC_API_DOES_NOT_EXPOSE_JACKSON);
        rules.put("NON_FINAL_FIELDS_HAVE_EXCEPTION", UtcpSharedStateRules.NON_FINAL_FIELDS_HAVE_EXCEPTION);
        rules.put("CANDIDATE_TYPE_FIELDS_HAVE_EXCEPTION", UtcpSharedStateRules.CANDIDATE_TYPE_FIELDS_HAVE_EXCEPTION);
        rules.put("EXCEPTION_REASONS_ARE_NOT_BLANK", UtcpSharedStateRules.EXCEPTION_REASONS_ARE_NOT_BLANK);
        rules.put("NO_STANDARD_STREAMS", CodingRules.NO_STANDARD_STREAMS);
        rules.put("NO_JAVA_UTIL_LOGGING", CodingRules.NO_JAVA_UTIL_LOGGING);
        rules.put("NO_JODA_TIME", CodingRules.NO_JODA_TIME);
        rules.put("NO_REGULAR_EXPRESSIONS", CodingRules.NO_REGULAR_EXPRESSIONS);
        rules.put("LOGGERS_ARE_PRIVATE_STATIC_FINAL", CodingRules.LOGGERS_ARE_PRIVATE_STATIC_FINAL);
        rules.put("HELPERS_HAVE_A_CORRESPONDING_CLASS", CodingRules.HELPERS_HAVE_A_CORRESPONDING_CLASS);
        rules.put("UTILS_ARE_FINAL", CodingRules.UTILS_ARE_FINAL);
        rules.put("UTILS_HAVE_ONLY_STATIC_METHODS", CodingRules.UTILS_HAVE_ONLY_STATIC_METHODS);
        rules.put("UTILS_HAVE_NO_STATE", CodingRules.UTILS_HAVE_NO_STATE);
        rules.put("UTILS_HAVE_ONLY_PRIVATE_CONSTRUCTORS", CodingRules.UTILS_HAVE_ONLY_PRIVATE_CONSTRUCTORS);
        return Collections.unmodifiableMap(rules);
    }
}
