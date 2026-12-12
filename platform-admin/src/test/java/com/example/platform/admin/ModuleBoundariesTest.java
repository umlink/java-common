package com.example.platform.admin;

import com.baomidou.mybatisplus.annotation.TableName;
import com.example.platform.agent.AgentModule;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Controller;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.annotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

class ModuleBoundariesTest {
    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages("com.example.platform");

    @Test
    void sharedModulesOnlyDependOnSharedCodeWithinTheProject() {
        var sharedPackages = resideInAnyPackage("com.example.platform.common..",
                "com.example.platform.framework..", "com.example.platform.infrastructure..");
        classes().that(sharedPackages).should().onlyDependOnClassesThat(
                sharedPackages.or(resideOutsideOfPackage("com.example.platform..")))
                .check(PRODUCTION);
    }

    @Test
    void commonContractsAreIndependentOfSpring() {
        noClasses().that().resideInAPackage("com.example.platform.common..")
                .should().dependOnClassesThat().resideInAPackage("org.springframework..")
                .check(PRODUCTION);
    }

    @Test
    void businessModulesDoNotDependOnApplications() {
        noClasses().that().resideOutsideOfPackages("com.example.platform.admin..", "com.example.platform.h5..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.example.platform.admin..", "com.example.platform.h5..")
                .check(PRODUCTION);
    }

    @Test
    void domainUsesOnlyDomainAndJavaTypes() {
        classes().that().resideInAPackage("..domain..")
                .should().onlyDependOnClassesThat().resideInAnyPackage("java..", "..domain..")
                .check(PRODUCTION);
    }

    @Test
    void agentPersistenceIsInternalToTheModuleAndItsUseCases() {
        classes().that().resideInAPackage("com.example.platform.agent.mapper..")
                .should().onlyHaveDependentClassesThat(resideInAnyPackage(
                        "com.example.platform.agent.mapper..", "com.example.platform.agent.service..")
                        .or(equivalentTo(AgentModule.class)))
                .check(PRODUCTION);
    }

    @Test
    void mappersDoNotCallBackIntoUseCases() {
        noClasses().that().resideInAPackage("com.example.platform..mapper..")
                .should().dependOnClassesThat().resideInAPackage("com.example.platform..service..")
                .check(PRODUCTION);
    }

    @Test
    void httpEntryPointsDoNotDependOnPersistenceTypes() {
        noClasses().that().resideInAnyPackage("..controller..", "..dto.request..", "..dto.response..")
                .or().areMetaAnnotatedWith(Controller.class)
                .should().dependOnClassesThat(resideInAnyPackage(
                        "com.example.platform..mapper..", "com.baomidou.mybatisplus..")
                        .or(annotatedWith(TableName.class)))
                .check(PRODUCTION);
    }

    @Test
    void servicesAreIndependentOfHttpEntryPoints() {
        noClasses().that().resideInAPackage("..service..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "..controller..", "..dto.request..", "..dto.response..",
                        "jakarta.servlet..", "org.springframework.web..", "org.springframework.http..")
                .check(PRODUCTION);
    }
}
