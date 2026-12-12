package com.example.platform.admin;

import com.baomidou.mybatisplus.annotation.TableName;
import com.example.platform.PlatformApplication;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Controller;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.annotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

class ModuleBoundariesTest {
    private static final String ROOT = PlatformApplication.class.getPackageName();
    private static final String ADMIN = ROOT + ".admin..";
    private static final String COMMON = ROOT + ".common..";
    private static final String FRAMEWORK = ROOT + ".framework..";
    private static final String INFRASTRUCTURE = ROOT + ".infrastructure..";
    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages(ROOT);

    @Test
    void topLevelPackagesAreFreeOfCycles() {
        slices().matching(ROOT + ".(*)..").should().beFreeOfCycles().check(PRODUCTION);
    }

    @Test
    void serviceCapabilitiesAreFreeOfCycles() {
        // Keep the business name in the slice so two modules' query packages stay distinct.
        slices().matching(ROOT + ".(*).service.(*)..").should().beFreeOfCycles().check(PRODUCTION);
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
    void onlyAdminAndApplicationCanDependOnAdmin() {
        var admin = resideInAPackage(ADMIN);
        classes().that(admin).should().onlyHaveDependentClassesThat(admin.or(equivalentTo(PlatformApplication.class)))
                .check(PRODUCTION);
    }

    @Test
    void domainUsesOnlyProjectDomainAndJavaTypes() {
        classes().that().resideInAPackage("..domain..")
                .should().onlyDependOnClassesThat().resideInAnyPackage("java..", ROOT + ".*.domain..")
                .check(PRODUCTION);
    }

    @Test
    void businessDomainsAreIndependent() {
        slices().matching(ROOT + ".(*).domain..").should().notDependOnEachOther().check(PRODUCTION);
    }

    @Test
    void httpEntryPointsDoNotDependOnPersistenceTypes() {
        noClasses().that().resideInAnyPackage(ADMIN, ROOT + ".h5..", "..controller..", "..dto.request..", "..dto.response..")
                .or().areMetaAnnotatedWith(Controller.class)
                .should().dependOnClassesThat(resideInAnyPackage(
                        ROOT + "..mapper..", "com.baomidou.mybatisplus..", "org.apache.ibatis..", "org.mybatis..",
                        "java.sql..", "javax.sql..", "org.springframework.jdbc..")
                        .or(annotatedWith(TableName.class)))
                .check(PRODUCTION);
    }

    @Test
    void servicesAreIndependentOfHttpEntryPoints() {
        noClasses().that().resideInAPackage("..service..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "..controller..", "..dto.request..", "..dto.response..", "..framework.web..", "..common.web..",
                        "jakarta.servlet..", "org.springframework.web..", "org.springframework.http..")
                .check(PRODUCTION);
    }
}
