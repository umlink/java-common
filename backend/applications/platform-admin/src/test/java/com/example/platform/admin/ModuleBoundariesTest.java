package com.example.platform.admin;

import com.baomidou.mybatisplus.annotation.TableName;
import com.example.platform.admin.agent.dto.response.CreatedAgent;
import com.example.platform.common.web.ApiResponse;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Import;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpEntity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.annotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
    void onlyStorageAdapterDependsOnAwsSdk() {
        noClasses().that().resideOutsideOfPackage("com.example.platform.infrastructure.storage.s3..")
                .should().dependOnClassesThat().resideInAPackage("software.amazon.awssdk..")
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
    void topLevelPackagesAreAcyclic() {
        slices().matching("com.example.platform.(*)..").should().beFreeOfCycles().check(PRODUCTION);
    }

    @Test
    void adminDoesNotDependOnH5() {
        noClasses().that().resideInAPackage("com.example.platform.admin..")
                .should().dependOnClassesThat().resideInAPackage("com.example.platform.h5..")
                .check(PRODUCTION);
    }

    static Stream<Class<?>> businessModules() {
        return PRODUCTION.that(resideInAnyPackage("com.example.platform.admin..").and(annotatedWith(Import.class)))
                .stream().flatMap(type -> Stream.of(type.reflect().getDeclaredAnnotation(Import.class).value()))
                .distinct();
    }

    static Stream<Class<?>> persistentModules() {
        return businessModules().filter(type -> type.isAnnotationPresent(MapperScan.class));
    }

    @ParameterizedTest
    @MethodSource("persistentModules")
    void onlyTheOwningModuleCanUseItsPersistence(Class<?> module) {
        String root = module.getPackageName();
        classes().that().resideInAPackage(root + "..mapper..")
                .should().onlyHaveDependentClassesThat(resideInAnyPackage(root + "..mapper..", root + "..service..")
                        .or(equivalentTo(module)))
                .check(PRODUCTION);
    }

    @ParameterizedTest
    @MethodSource("businessModules")
    void businessModulesMayOnlyUseAnotherModulesPublicApi(Class<?> module) {
        String root = module.getPackageName();
        classes().that().resideInAPackage(root + "..")
                .should().onlyDependOnClassesThat(resideOutsideOfPackage("com.example.platform..")
                        .or(resideInAnyPackage(root + "..", "com.example.platform.*.api..",
                                "com.example.platform.common..", "com.example.platform.infrastructure..")))
                .check(PRODUCTION);
    }

    @Test
    void mappersDoNotCallBackIntoUseCases() {
        noClasses().that().resideInAPackage("com.example.platform..mapper..")
                .should().dependOnClassesThat().resideInAPackage("com.example.platform..service..")
                .check(PRODUCTION);
    }

    @Test
    void adminControllersAndSecurityConfigurationsStayInsideTheirFeature() {
        classes().that().resideInAPackage("com.example.platform.admin..")
                .and().areMetaAnnotatedWith(Controller.class)
                .should().resideInAPackage("com.example.platform.admin.*..controller")
                .check(PRODUCTION);
        methods().that().areDeclaredInClassesThat().resideInAPackage("com.example.platform.admin..")
                .and().haveRawReturnType(SecurityFilterChain.class)
                .should().beDeclaredInClassesThat().resideInAPackage("com.example.platform.admin..security")
                .check(PRODUCTION);
    }

    @Test
    void jsonEndpointsUseTheirOwnRequestAndResponsePackages() {
        var controllers = PRODUCTION.that(resideInAnyPackage("com.example.platform.admin..")
                .and(annotatedWith(RestController.class)));
        assertThat(controllers).isNotEmpty();
        for (var controller : controllers) {
            String feature = controller.getPackageName().replaceFirst("\\.controller$", "");
            for (Method method : controller.reflect().getDeclaredMethods()) {
                if (!AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class)) {
                    continue;
                }
                var data = ResolvableType.forMethodReturnType(method);
                if (HttpEntity.class.isAssignableFrom(data.toClass())) {
                    data = data.as(HttpEntity.class).getGeneric(0);
                }
                if (data.resolve() == ApiResponse.class) {
                    checkJsonPayloads(method, feature, data.getGeneric(0));
                }
            }
        }
    }

    private static void checkJsonPayloads(Method method, String feature, ResolvableType result) {
        for (Parameter parameter : method.getParameters()) {
            if (parameter.isAnnotationPresent(RequestBody.class)) {
                checkDto(ResolvableType.forType(parameter.getParameterizedType()), feature + ".dto.request");
            }
        }
        checkDto(result, feature + ".dto.response");
    }

    private static void checkDto(ResolvableType type, String expectedPackage) {
        if (type.isArray()) {
            checkDto(type.getComponentType(), expectedPackage);
            return;
        }
        Class<?> payload = type.toClass();
        if (payload.getPackageName().startsWith("com.example.platform.")) {
            assertThat(payload.getPackageName() + ".").as("HTTP payload %s", payload)
                    .startsWith(expectedPackage + ".");
        }
        for (var argument : type.getGenerics()) {
            checkDto(argument, expectedPackage);
        }
    }

    @Test
    void collectionPayloadsCheckTheElementOwner() {
        var agents = ResolvableType.forClassWithGenerics(List.class, CreatedAgent.class);
        checkDto(agents, "com.example.platform.admin.agent.dto.response");
        assertThrows(AssertionError.class, () -> checkDto(agents, "com.example.platform.admin.other.dto.response"));
    }

    @Test
    void httpDtosAreIndependentOfControllersSecurityAndServices() {
        noClasses().that().resideInAnyPackage("com.example.platform.admin..dto.request..",
                        "com.example.platform.admin..dto.response..")
                .should().dependOnClassesThat().resideInAnyPackage("..controller..", "..security..", "..service..")
                .check(PRODUCTION);
    }

    @Test
    void httpEntryPointsDoNotDependOnPersistenceTypes() {
        noClasses().that().resideInAnyPackage("com.example.platform.admin..", "com.example.platform.h5..")
                .and().resideOutsideOfPackages("com.example.platform.admin.config..", "com.example.platform.h5.config..")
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
                        "com.example.platform.admin..", "com.example.platform.h5..",
                        "jakarta.servlet..", "org.springframework.web..", "org.springframework.http..")
                .check(PRODUCTION);
    }
}
