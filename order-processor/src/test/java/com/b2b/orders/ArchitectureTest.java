package com.b2b.orders;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** RNF-07: the hexagon is a verifiable invariant, not a convention. */
@AnalyzeClasses(packages = "com.b2b.orders", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    private static final String DOMAIN = "com.b2b.orders.domain..";
    private static final String APPLICATION = "com.b2b.orders.application..";
    private static final String INFRASTRUCTURE = "com.b2b.orders.infrastructure..";
    private static final String CONFIG = "com.b2b.orders.infrastructure.config..";
    private static final String OBSERVABILITY = "com.b2b.orders.infrastructure.observability..";
    private static final String[] JDK_ALLOWLIST = {
        "java.lang..", "java.util..", "java.util.function..", "java.util.regex..", "java.math..", "java.time.."
    };

    /** Time and randomness enter through Clock and IdGeneratorPort, so the core stays deterministic and testable. */
    private static final DescribedPredicate<JavaMethodCall> AMBIENT_TIME_OR_RANDOMNESS =
            new DescribedPredicate<>("read the wall clock or generate random ids") {
                @Override
                public boolean test(JavaMethodCall call) {
                    String owner = call.getTargetOwner().getFullName();
                    String name = call.getName();
                    return (owner.startsWith("java.time.") && (name.equals("now") || name.startsWith("system")))
                            || (owner.equals("java.util.UUID") && name.equals("randomUUID"))
                            || (owner.equals("java.lang.System")
                                    && (name.equals("currentTimeMillis") || name.equals("nanoTime")));
                }
            };

    private static String[] allowedFor(String... layers) {
        String[] allowed = new String[JDK_ALLOWLIST.length + layers.length];
        System.arraycopy(JDK_ALLOWLIST, 0, allowed, 0, JDK_ALLOWLIST.length);
        System.arraycopy(layers, 0, allowed, JDK_ALLOWLIST.length, layers.length);
        return allowed;
    }

    @ArchTest
    static final ArchRule domain_depends_only_on_a_jdk_allowlist_and_itself =
            classes().that().resideInAPackage(DOMAIN).should().onlyDependOnClassesThat()
                    .resideInAnyPackage(allowedFor(DOMAIN));

    @ArchTest
    static final ArchRule application_depends_only_on_a_jdk_allowlist_domain_and_itself =
            classes().that().resideInAPackage(APPLICATION).should().onlyDependOnClassesThat()
                    .resideInAnyPackage(allowedFor(DOMAIN, APPLICATION));

    @ArchTest
    static final ArchRule domain_does_not_depend_on_application_or_infrastructure =
            noClasses().that().resideInAPackage(DOMAIN).should().dependOnClassesThat()
                    .resideInAnyPackage(APPLICATION, INFRASTRUCTURE);

    @ArchTest
    static final ArchRule core_never_reads_the_wall_clock_or_random_ids =
            noClasses().that().resideInAnyPackage(DOMAIN, APPLICATION).should()
                    .callMethodWhere(AMBIENT_TIME_OR_RANDOMNESS);

    @ArchTest
    static final ArchRule adapters_do_not_depend_on_each_other_nor_on_config =
            slices().matching("com.b2b.orders.infrastructure.(*)..")
                    .namingSlices("adapter $1")
                    .should().notDependOnEachOther()
                    .ignoreDependency(JavaClass.Predicates.resideInAnyPackage(CONFIG), DescribedPredicate.alwaysTrue())
                    .ignoreDependency(DescribedPredicate.alwaysTrue(), JavaClass.Predicates.resideInAnyPackage(OBSERVABILITY))
                    .because("each adapter implements one port; only the config package wires them together and observability holds the shared MDC keys");

    @ArchTest
    static final ArchRule layers_are_free_of_cycles =
            slices().matching("com.b2b.orders.(*)..").should().beFreeOfCycles();

    @ArchTest
    static final ArchRule domain_subpackages_are_free_of_cycles =
            slices().matching("com.b2b.orders.domain.(*)..").should().beFreeOfCycles();
}
