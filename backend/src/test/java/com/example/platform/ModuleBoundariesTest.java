package com.example.platform;

import com.baomidou.mybatisplus.annotation.TableName;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.stereotype.Controller;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.annotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

class ModuleBoundariesTest {
    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages("com.example.platform");

    @Test
    void sharedPackagesOnlyDependOnSharedCodeWithinTheProject() {
        var sharedPackages = resideInAnyPackage("com.example.platform.common..",
                "com.example.platform.framework..", "com.example.platform.infrastructure..");
        classes().that(sharedPackages).should().onlyDependOnClassesThat(
                sharedPackages.or(resideOutsideOfPackage("com.example.platform..")))
                .check(PRODUCTION);
    }

    @ParameterizedTest
    @ValueSource(strings = {"agent", "user", "chat"})
    void domainAndBusinessDependenciesStayLocal(String business) {
        String own = "com.example.platform." + business;
        classes().that().resideInAPackage(own + ".domain..")
                .should().onlyDependOnClassesThat().resideInAnyPackage("java..", own + ".domain..")
                .check(PRODUCTION);
        noClasses().that().resideInAPackage(own + "..").should().dependOnClassesThat(
                resideInAnyPackage("com.example.platform.agent..", "com.example.platform.user..",
                        "com.example.platform.chat..")
                        .and(resideOutsideOfPackage(own + ".."))
                        .and(resideOutsideOfPackage("..api.."))).check(PRODUCTION);
    }

    @Test
    void topLevelPackagesHaveNoCycles() {
        slices().matching("com.example.platform.(*)..").should().beFreeOfCycles().check(PRODUCTION);
    }

    @Test
    void entryPointsDoNotReachAcrossClientsOrIntoAdapters() {
        noClasses().that().resideInAPackage("..admin..").should().dependOnClassesThat()
                .resideInAPackage("..h5..").check(PRODUCTION);
        noClasses().that().resideInAPackage("..h5..").should().dependOnClassesThat()
                .resideInAPackage("..admin..").check(PRODUCTION);
        noClasses().that().resideInAnyPackage("..admin..", "..h5..").should().dependOnClassesThat()
                .resideInAnyPackage("..chat.redis..", "..chat.storage..", "..chat.provider..",
                        "org.springframework.data.redis..", "software.amazon.awssdk..").check(PRODUCTION);
    }

    @Test
    void storageSdkIsConfinedToStorage() {
        noClasses().that().resideOutsideOfPackage("..chat.storage..").should().dependOnClassesThat()
                .resideInAPackage("software.amazon.awssdk..").check(PRODUCTION);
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
