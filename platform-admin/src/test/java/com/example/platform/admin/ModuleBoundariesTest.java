package com.example.platform.admin;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Controller;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

class ModuleBoundariesTest {
    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages("com.example.platform");

    @Test
    void domainUsesOnlyDomainAndJavaTypes() {
        classes().that().resideInAPackage("..domain..")
                .should().onlyDependOnClassesThat().resideInAnyPackage("java..", "..domain..")
                .check(PRODUCTION);
    }

    @Test
    void controllersDoNotDependOnPersistenceMappers() {
        noClasses().that().resideInAPackage("..controller..").or().areMetaAnnotatedWith(Controller.class)
                .should().dependOnClassesThat().resideInAPackage("com.example.platform..mapper..")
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
