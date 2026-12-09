package io.nncdevel.utcp.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.codeUnits;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMember;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Rules on the direction of dependencies between the modules and packages of java-utcp.
 *
 * <p>
 * Each module scans only its own classes, so a cross-module rule is stated from the side of the depending class: the
 * module that owns the class checks where its dependencies point. Rules whose subject is one kind of module allow an
 * empty subject, because the other modules have no such classes.
 */
public final class DependencyRules {

    /** Keeps utcp-core free of protocol modules, so that protocols are added without changing the core. */
    public static final ArchRule CORE_DOES_NOT_DEPEND_ON_PROTOCOL_MODULES = noClasses().that(areInCore())
            .should()
            .dependOnClassesThat(areInProtocolModule())
            .because("protocols are added as modules without changing the core")
            .allowEmptyShould(true);

    /**
     * Restricts protocol modules to the core packages meant for them; {@code impl} and the root package (the
     * {@code Utcp} entry point) stay replaceable.
     */
    public static final ArchRule PROTOCOL_MODULES_USE_ONLY_CORE_PACKAGES_FOR_PROTOCOLS = noClasses()
            .that(areInProtocolModule())
            .should()
            .dependOnClassesThat(areInCoreOutsideOfPackagesForProtocols())
            .because("protocol modules use only " + UtcpPackages.CORE_PACKAGES_FOR_PROTOCOLS
                    + " of the core, so that the core implementation can be replaced")
            .allowEmptyShould(true);

    /** Keeps protocol modules independent of each other, except that any of them may use utcp-openapi. */
    public static final ArchRule PROTOCOL_MODULES_DO_NOT_DEPEND_ON_EACH_OTHER = classes().that(areInProtocolModule())
            .should(notDependOnOtherProtocolModulesExceptOpenApi())
            .because("users pick only the protocols they need")
            .allowEmptyShould(true);

    /** Keeps the examples out of everything that is published. */
    public static final ArchRule NOTHING_DEPENDS_ON_EXAMPLES = noClasses().that()
            .resideOutsideOfPackage(UtcpPackages.EXAMPLES + "..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage(UtcpPackages.EXAMPLES + "..")
            .because("the examples are not published")
            .allowEmptyShould(true);

    /** Forbids dependency cycles between packages. */
    public static final ArchRule NO_PACKAGE_CYCLES = slices().matching(UtcpPackages.ROOT + ".(**)")
            .should()
            .beFreeOfCycles()
            .because("change impact must stay traceable");

    /**
     * Keeps Jackson types out of the signatures of public members of public classes, except in {@code .internal}
     * packages.
     */
    public static final ArchRule PUBLIC_API_DOES_NOT_EXPOSE_JACKSON = CompositeArchRule
            .of(codeUnits().that(arePublicApi())
                    .should(notExposeJacksonTypesInCodeUnits())
                    .because("users must not be tied to a Jackson version")
                    .allowEmptyShould(true))
            .and(fields().that(arePublicApi())
                    .should(notExposeJacksonTypesInFields())
                    .because("users must not be tied to a Jackson version")
                    .allowEmptyShould(true));

    private DependencyRules() {
    }

    private static DescribedPredicate<JavaClass> areInCore() {
        return DescribedPredicate.describe("are in utcp-core", c -> UtcpPackages.isCore(c.getPackageName()));
    }

    private static DescribedPredicate<JavaClass> areInProtocolModule() {
        return DescribedPredicate.describe("are in a protocol module",
                c -> UtcpPackages.protocolModuleOf(c.getPackageName()).isPresent());
    }

    private static DescribedPredicate<JavaClass> areInCoreOutsideOfPackagesForProtocols() {
        return DescribedPredicate.describe("are in utcp-core outside of " + UtcpPackages.CORE_PACKAGES_FOR_PROTOCOLS,
                c -> UtcpPackages.isCore(c.getPackageName())
                        && !UtcpPackages.isCorePackageForProtocols(c.getPackageName()));
    }

    private static ArchCondition<JavaClass> notDependOnOtherProtocolModulesExceptOpenApi() {
        return new ArchCondition<>("not depend on other protocol modules except " + UtcpPackages.OPENAPI) {
            @Override
            public void check(JavaClass item, ConditionEvents events) {
                Optional<String> own = UtcpPackages.protocolModuleOf(item.getPackageName());
                for (Dependency dependency : item.getDirectDependenciesFromSelf()) {
                    Optional<String> target = UtcpPackages.protocolModuleOf(
                            dependency.getTargetClass().getPackageName());
                    if (target.isPresent() && !target.equals(own) && !target.get().equals(UtcpPackages.OPENAPI)) {
                        events.add(SimpleConditionEvent.violated(dependency, dependency.getDescription()
                                + " crosses from module " + own.orElse("?") + " to module " + target.get()));
                    }
                }
            }
        };
    }

    private static DescribedPredicate<JavaMember> arePublicApi() {
        return DescribedPredicate.describe("are public members of public classes outside of .internal packages",
                member -> member.getModifiers().contains(JavaModifier.PUBLIC)
                        && member.getOwner().getModifiers().contains(JavaModifier.PUBLIC)
                        && !isInInternalPackage(member.getOwner().getPackageName()));
    }

    /**
     * Tests if a package is an {@code internal} package or below one. The name is matched as a whole segment, so that a
     * package such as {@code internalized} stays public API.
     */
    private static boolean isInInternalPackage(String packageName) {
        return (packageName + ".").contains(".internal.");
    }

    private static ArchCondition<JavaCodeUnit> notExposeJacksonTypesInCodeUnits() {
        return new ArchCondition<>("not expose Jackson types in their signature (types, parameters, throws clause)") {
            @Override
            public void check(JavaCodeUnit codeUnit, ConditionEvents events) {
                Set<JavaClass> involved = new HashSet<>(codeUnit.getReturnType().getAllInvolvedRawTypes());
                codeUnit.getParameterTypes().forEach(t -> involved.addAll(t.getAllInvolvedRawTypes()));
                involved.addAll(codeUnit.getExceptionTypes());
                reportJacksonTypes(codeUnit, involved, events);
            }
        };
    }

    private static ArchCondition<JavaField> notExposeJacksonTypesInFields() {
        return new ArchCondition<>("not expose Jackson types in their type") {
            @Override
            public void check(JavaField field, ConditionEvents events) {
                reportJacksonTypes(field, field.getType().getAllInvolvedRawTypes(), events);
            }
        };
    }

    /**
     * Reports each Jackson type a member exposes. Jackson 3 keeps its annotations in {@code com.fasterxml.jackson}, and
     * jackson-databind brings them onto the compile classpath, so both roots count.
     */
    private static void reportJacksonTypes(JavaMember member, Set<JavaClass> involved, ConditionEvents events) {
        for (JavaClass type : involved) {
            if (UtcpPackages.isInOrUnder(type.getPackageName(), "tools.jackson")
                    || UtcpPackages.isInOrUnder(type.getPackageName(), "com.fasterxml.jackson")) {
                events.add(SimpleConditionEvent.violated(member, member.getFullName() + " exposes " + type.getName()));
            }
        }
    }
}
