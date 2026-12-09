package io.nncdevel.utcp.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.members;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMember;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.HashSet;
import java.util.Set;

/** Rules for utcp-core that keep the core independent of protocol modules and Jackson-free in its API. */
@AnalyzeClasses(packages = "io.nncdevel.utcp", importOptions = ImportOption.DoNotIncludeTests.class)
class CoreArchitectureTest {

    static final String[] CORE_PACKAGES = {"io.nncdevel.utcp", "io.nncdevel.utcp.data..", "io.nncdevel.utcp.spi..",
            "io.nncdevel.utcp.registry..", "io.nncdevel.utcp.impl..", "io.nncdevel.utcp.client..",
            "io.nncdevel.utcp.exception..", "io.nncdevel.utcp.json.."};

    static final String[] PROTOCOL_PACKAGES = {"io.nncdevel.utcp.openapi..", "io.nncdevel.utcp.http..",
            "io.nncdevel.utcp.text..", "io.nncdevel.utcp.file..", "io.nncdevel.utcp.cli..", "io.nncdevel.utcp.mcp..",
            "io.nncdevel.utcp.websocket..", "io.nncdevel.utcp.socket..", "io.nncdevel.utcp.examples.."};

    @ArchTest
    static final ArchRule coreDoesNotDependOnProtocolModules = noClasses().that()
            .resideInAnyPackage(CORE_PACKAGES)
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(PROTOCOL_PACKAGES)
            .because("protocols are added as modules without changing the core");

    @ArchTest
    static final ArchRule noPackageCycles = slices().matching("io.nncdevel.utcp.(**)")
            .should()
            .beFreeOfCycles()
            .because("change impact must stay traceable");

    @ArchTest
    static final ArchRule publicApiDoesNotExposeJackson = members().that(arePublicApi())
            .should(notExposeJacksonTypes())
            .because("users must not be tied to a Jackson version");

    private static DescribedPredicate<JavaMember> arePublicApi() {
        return new DescribedPredicate<>("are public members of public API classes") {
            @Override
            public boolean test(JavaMember member) {
                JavaClass owner = member.getOwner();
                return member.getModifiers().contains(JavaModifier.PUBLIC)
                        && owner.getModifiers().contains(JavaModifier.PUBLIC)
                        && !owner.getPackageName().contains(".internal");
            }
        };
    }

    private static ArchCondition<JavaMember> notExposeJacksonTypes() {
        return new ArchCondition<>("not expose Jackson types in their signature") {
            @Override
            public void check(JavaMember member, ConditionEvents events) {
                Set<JavaClass> involved = new HashSet<>();
                if (member instanceof JavaCodeUnit codeUnit) {
                    involved.addAll(codeUnit.getReturnType().getAllInvolvedRawTypes());
                    codeUnit.getParameterTypes().forEach(t -> involved.addAll(t.getAllInvolvedRawTypes()));
                } else if (member instanceof JavaField field) {
                    involved.addAll(field.getType().getAllInvolvedRawTypes());
                }
                for (JavaClass type : involved) {
                    if (type.getPackageName().startsWith("tools.jackson")
                            || type.getPackageName().startsWith("com.fasterxml.jackson")) {
                        events.add(SimpleConditionEvent.violated(member,
                                member.getFullName() + " exposes " + type.getName()));
                    }
                }
            }
        };
    }
}
