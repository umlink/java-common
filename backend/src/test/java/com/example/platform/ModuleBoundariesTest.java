package com.example.platform;

import com.baomidou.mybatisplus.annotation.TableName;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Controller;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.annotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

class ModuleBoundariesTest {
    private static final String ROOT = PlatformApplication.class.getPackageName();
    private static final String MODULES = ROOT + ".modules";
    private static final String COMMON = ROOT + ".common..";
    private static final String FRAMEWORK = ROOT + ".framework..";
    private static final String INFRASTRUCTURE = ROOT + ".infrastructure..";
    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .importUrl(PlatformApplication.class.getProtectionDomain().getCodeSource().getLocation());

    @Test
    void productionPackagesHaveAnExplicitOwner() {
        classes().that().doNotHaveFullyQualifiedName(PlatformApplication.class.getName())
                .should().resideInAnyPackage(COMMON, FRAMEWORK, INFRASTRUCTURE, MODULES + ".*..")
                .check(PRODUCTION);
    }

    @Test
    void topLevelPackagesAreFreeOfCycles() {
        slices().matching(ROOT + ".(*)..").should().beFreeOfCycles().check(PRODUCTION);
    }

    @Test
    void businessModulesOnlyUseOtherModulesThroughPublicContracts() {
        slices().matching(MODULES + ".(*)..").should().beFreeOfCycles()
                .allowEmptyShould(true).check(PRODUCTION);
        // Apply the same rule to production modules and any examples included in this build.
        PRODUCTION.stream().map(type -> type.getPackageName())
                .filter(name -> name.startsWith(MODULES + "."))
                .map(name -> name.substring(MODULES.length() + 1).split("\\.")[0])
                .distinct().forEach(name -> {
                    String own = MODULES + "." + name + "..";
                    noClasses().that().resideInAPackage(own).should().dependOnClassesThat(
                            resideInAPackage(MODULES + "..").and(resideOutsideOfPackage(own))
                                    .and(resideOutsideOfPackage(MODULES + ".*.api..")))
                            .check(PRODUCTION);
                });
    }

    @Test
    void publishedContractsNeverExposeModuleInternals() {
        String api = MODULES + ".*.api..";
        noClasses().that().resideInAPackage(api).should().dependOnClassesThat(
                resideInAPackage(MODULES + "..").and(resideOutsideOfPackage(api)))
                .allowEmptyShould(true).check(PRODUCTION);
    }

    @Test
    void serviceCapabilitiesAreFreeOfCycles() {
        slices().matching(MODULES + ".(*).service.(*)..").should().beFreeOfCycles()
                .allowEmptyShould(true).check(PRODUCTION);
    }

    @Test
    void commonHasNoProjectDependenciesOutsideCommon() {
        var common = resideInAPackage(COMMON);
        classes().that(common).should().onlyDependOnClassesThat(
                common.or(resideOutsideOfPackage(ROOT + "..")))
                .check(PRODUCTION);
    }

    @Test
    void frameworkAndInfrastructureOnlyDependOnSharedCodeWithinTheProject() {
        classes().that().resideInAnyPackage(FRAMEWORK, INFRASTRUCTURE).should().onlyDependOnClassesThat(
                resideInAnyPackage(COMMON, FRAMEWORK, INFRASTRUCTURE).or(resideOutsideOfPackage(ROOT + "..")))
                .check(PRODUCTION);
    }

    @Test
    void businessControllersLiveInWebAdapters() {
        classes().that().resideInAPackage(MODULES + "..").and().areMetaAnnotatedWith(Controller.class)
                .should().resideInAPackage(MODULES + ".*.web..").allowEmptyShould(true).check(PRODUCTION);
    }

    @Test
    void onlyTheStorageAdapterUsesTheS3Sdk() {
        noClasses().that().resideOutsideOfPackage(ROOT + ".infrastructure.storage.s3..")
                .should().dependOnClassesThat().resideInAPackage("software.amazon.awssdk..")
                .check(PRODUCTION);
    }

    @Test
    void servicesCannotBeHiddenInsideWebAdapters() {
        noClasses().that().resideInAPackage(MODULES + ".*.web..")
                .should().resideInAnyPackage("..service..", "..domain..", "..mapper..")
                .allowEmptyShould(true).check(PRODUCTION);
    }

    @Test
    void onlyWebAdaptersDependOnTheirHttpTypes() {
        noClasses().that().resideInAPackage(MODULES + "..")
                .and().resideOutsideOfPackage(MODULES + ".*.web..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        MODULES + ".*.web..", "..controller..", "..dto.request..", "..dto.response..",
                        "..framework.web..", "..common.web..",
                        "jakarta.servlet..", "org.springframework.web..", "org.springframework.http..")
                .allowEmptyShould(true).check(PRODUCTION);
    }

    @Test
    void domainUsesOnlyProjectDomainAndJavaTypes() {
        classes().that().resideInAPackage("..domain..")
                .should().onlyDependOnClassesThat().resideInAnyPackage("java..", MODULES + ".*.domain..")
                .allowEmptyShould(true).check(PRODUCTION);
    }

    @Test
    void businessDomainsAreIndependent() {
        slices().matching(MODULES + ".(*).domain..").should().notDependOnEachOther().allowEmptyShould(true).check(PRODUCTION);
    }

    @Test
    void procurementAssistantCanOnlyQueryBusinessModules() {
        noClasses().that().resideInAPackage(MODULES + ".assistant..")
                .should().dependOnClassesThat(resideInAPackage(MODULES + ".*.api..")
                        .and(DescribedPredicate.describe("not on a read contract",
                                type -> !type.getName().matches(".+\\.(InventoryQuery|PurchaseQuery)(\\$.*)?"))))
                .check(PRODUCTION);
        noClasses().that().resideOutsideOfPackages(MODULES + ".purchase..", MODULES + ".inventory..")
                .should().dependOnClassesThat().haveFullyQualifiedName(MODULES + ".inventory.api.InventoryChange")
                .check(PRODUCTION);
        noClasses().that().resideOutsideOfPackage(MODULES + ".assistant..")
                .should().dependOnClassesThat().resideInAnyPackage("org.springframework.ai..", "com.openai..")
                .check(PRODUCTION);
    }

    @Test
    void httpEntryPointsDoNotDependOnPersistenceTypes() {
        noClasses().that().resideInAnyPackage(MODULES + ".*.web..", "..controller..", "..dto.request..", "..dto.response..")
                .or().areMetaAnnotatedWith(Controller.class)
                .should().dependOnClassesThat(resideInAnyPackage(
                        ROOT + "..mapper..", "com.baomidou.mybatisplus..", "org.apache.ibatis..", "org.mybatis..",
                        "java.sql..", "javax.sql..", "org.springframework.jdbc..")
                        .or(annotatedWith(TableName.class)))
                .allowEmptyShould(true).check(PRODUCTION);
    }
}
