package com.example.platform.architecture;

import com.example.platform.common.web.ApiResponse;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpEntity;
import org.springframework.http.MediaType;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.annotatedWith;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.metaAnnotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;

/** Each application runs these rules against its own production classpath. */
public abstract class ApplicationBoundaries {
    private final String application;
    private final String otherApplication;
    protected final List<Class<?>> businessModules;

    protected ApplicationBoundaries(Class<?> entryPoint, String otherApplication) {
        this.application = entryPoint.getPackageName();
        this.otherApplication = "com.example.platform." + otherApplication;
        this.businessModules = importedBusinessModules();
    }

    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .withImportOption(location -> !location.contains("/test-classes/"))
            .importPackages("com.example.platform");

    @Test
    protected void sharedModulesOnlyDependOnSharedCodeWithinTheProject() {
        var sharedPackages = resideInAnyPackage("com.example.platform.common..",
                "com.example.platform.framework..", "com.example.platform.infrastructure..");
        classes().that(sharedPackages).should().onlyDependOnClassesThat(
                sharedPackages.or(resideOutsideOfPackage("com.example.platform..")))
                .check(PRODUCTION);
    }

    @Test
    protected void commonContractsAreIndependentOfSpring() {
        noClasses().that().resideInAPackage("com.example.platform.common..")
                .should().dependOnClassesThat().resideInAPackage("org.springframework..")
                .check(PRODUCTION);
    }

    @Test
    protected void onlyStorageAdapterDependsOnAwsSdk() {
        noClasses().that().resideOutsideOfPackage("com.example.platform.infrastructure.storage.s3..")
                .should().dependOnClassesThat().resideInAPackage("software.amazon.awssdk..")
                .check(PRODUCTION);
    }

    @Test
    protected void businessModulesDoNotDependOnApplications() {
        noClasses().that().resideOutsideOfPackages("com.example.platform.admin..", "com.example.platform.h5..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.example.platform.admin..", "com.example.platform.h5..")
                .check(PRODUCTION);
    }

    @Test
    protected void domainUsesOnlyDomainAndJavaTypes() {
        classes().that().resideInAPackage("..domain..")
                .should().onlyDependOnClassesThat().resideInAnyPackage("java..", "..domain..")
                .allowEmptyShould(true).check(PRODUCTION);
    }

    @Test
    protected void topLevelPackagesAreAcyclic() {
        slices().matching("com.example.platform.(*)..").should().beFreeOfCycles().check(PRODUCTION);
    }

    @Test
    protected void applicationsAreIndependent() {
        noClasses().that().resideInAPackage(application + "..")
                .should().dependOnClassesThat().resideInAPackage(otherApplication + "..")
                .check(PRODUCTION);
    }

    private List<Class<?>> importedBusinessModules() {
        return PRODUCTION.that(resideInAnyPackage(application + "..").and(annotatedWith(Import.class)))
                .stream().flatMap(type -> Stream.of(type.reflect().getDeclaredAnnotation(Import.class).value()))
                .filter(type -> businessPackage(type.getPackageName()))
                .distinct().toList();
    }

    private static boolean businessPackage(String name) {
        String root = "com.example.platform.";
        if (!name.startsWith(root)) {
            return false;
        }
        String module = name.substring(root.length());
        return !module.contains(".") && !List.of("admin", "h5", "common", "framework", "infrastructure").contains(module);
    }

    @Test
    protected void architectureChecksIncludeEveryInstalledMapperModule() {
        var installed = PRODUCTION.stream()
                .filter(type -> type.isAnnotatedWith("org.mybatis.spring.annotation.MapperScan"))
                .<Class<?>>map(type -> type.reflect()).toList();
        assertThat(businessModules).containsAll(installed);
    }

    @Test
    protected void businessModulesRespectBoundaries() {
        for (var module : businessModules) {
            businessModulesMayOnlyUseAnotherModulesPublicApi(module);
            onlyTheOwningModuleCanUseItsPersistence(module);
        }
    }

    private void onlyTheOwningModuleCanUseItsPersistence(Class<?> module) {
        String root = module.getPackageName();
        boolean scansMappers = PRODUCTION.get(module).isAnnotatedWith("org.mybatis.spring.annotation.MapperScan");
        classes().that().resideInAPackage(root + "..mapper..")
                .should().onlyHaveDependentClassesThat(resideInAnyPackage(root + "..mapper..", root + "..service..")
                        .or(equivalentTo(module)))
                .allowEmptyShould(!scansMappers).check(PRODUCTION);
    }

    private void businessModulesMayOnlyUseAnotherModulesPublicApi(Class<?> module) {
        String root = module.getPackageName();
        classes().that().resideInAPackage(root + "..")
                .should().onlyDependOnClassesThat(resideOutsideOfPackage("com.example.platform..")
                        .or(resideInAnyPackage(root + "..", "com.example.platform.*.api..",
                                "com.example.platform.common..", "com.example.platform.infrastructure..")))
                .check(PRODUCTION);
    }

    @Test
    protected void mappersDoNotCallBackIntoUseCases() {
        checkMapperDependencies(PRODUCTION);
    }

    protected static void checkMapperDependencies(JavaClasses types) {
        noClasses().that().resideInAPackage("com.example.platform..mapper..")
                .should().dependOnClassesThat().resideInAPackage("com.example.platform..service..")
                .allowEmptyShould(true).check(types);
    }

    @Test
    protected void applicationControllersAndSecurityConfigurationsStayInsideTheirFeature() {
        classes().that().resideInAPackage(application + "..")
                .and().areMetaAnnotatedWith(Controller.class)
                .should().resideInAPackage(application + ".*..controller")
                .allowEmptyShould(true).check(PRODUCTION);
        methods().that().areDeclaredInClassesThat().resideInAPackage(application + "..")
                .and().haveRawReturnType(SecurityFilterChain.class)
                .should().beDeclaredInClassesThat().resideInAPackage(application + "..security")
                .allowEmptyShould(true).check(PRODUCTION);
    }

    @Test
    protected void jsonEndpointsUseTheirOwnRequestAndResponsePackages() {
        var controllers = PRODUCTION.that(resideInAnyPackage(application + "..")
                .and(metaAnnotatedWith(Controller.class)));
        for (var controller : controllers) {
            checkEndpoints(controller.reflect());
        }
    }

    protected static void checkEndpoints(Class<?> controller) {
        String feature = controller.getPackageName().replaceFirst("\\.controller$", "");
        var mappings = MethodIntrospector.selectMethods(controller,
                (MethodIntrospector.MetadataLookup<RequestMapping>) method ->
                        AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class));
        mappings.forEach((method, mapping) -> {
            if (HttpEntity.class.isAssignableFrom(method.getReturnType())
                    || AnnotatedElementUtils.hasAnnotation(controller, ResponseBody.class)
                    || AnnotatedElementUtils.hasAnnotation(method, ResponseBody.class)) {
                checkJsonPayloads(controller, method, feature, mapping);
            }
        });
    }

    private static void checkJsonPayloads(Class<?> controller, Method method, String feature, RequestMapping mapping) {
        for (Parameter parameter : method.getParameters()) {
            if (parameter.isAnnotationPresent(RequestBody.class)) {
                checkDto(ResolvableType.forType(parameter.getParameterizedType()), feature + ".dto.request");
            }
        }
        var result = ResolvableType.forMethodReturnType(method, controller);
        if (HttpEntity.class.isAssignableFrom(result.toClass())) {
            result = result.as(HttpEntity.class).getGeneric(0);
        }
        if (result.resolve() != ApiResponse.class && !isJsonResponse(controller, mapping, result.toClass())) {
            return;
        }
        assertThat(result.resolve()).as("Business JSON response of %s", method).isEqualTo(ApiResponse.class);
        checkDto(result.getGeneric(0), feature + ".dto.response");
    }

    private static boolean isJsonResponse(Class<?> controller, RequestMapping mapping, Class<?> type) {
        if (type == void.class || type == Void.class) {
            return false;
        }
        var parent = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
        String[] produces = mapping.produces().length == 0 && parent != null ? parent.produces() : mapping.produces();
        if (produces.length > 0) {
            return Stream.of(produces).map(MediaType::parseMediaType)
                    .anyMatch(media -> media.isCompatibleWith(MediaType.APPLICATION_JSON)
                            || "json".equalsIgnoreCase(media.getSubtypeSuffix()));
        }
        return type != byte[].class && type != String.class && !Resource.class.isAssignableFrom(type)
                && !ResponseBodyEmitter.class.isAssignableFrom(type) && !StreamingResponseBody.class.isAssignableFrom(type);
    }

    protected static void checkDto(ResolvableType type, String expectedPackage) {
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
    protected void httpDtosAreIndependentOfControllersSecurityAndServices() {
        noClasses().that().resideInAnyPackage(application + "..dto.request..",
                        application + "..dto.response..")
                .should().dependOnClassesThat().resideInAnyPackage("..controller..", "..security..", "..service..")
                .allowEmptyShould(true).check(PRODUCTION);
    }

    @Test
    protected void httpEntryPointsDoNotDependOnPersistenceTypes() {
        noClasses().that().resideInAnyPackage("com.example.platform.admin..", "com.example.platform.h5..")
                .and().resideOutsideOfPackages("com.example.platform.admin.config..", "com.example.platform.h5.config..")
                .or().areMetaAnnotatedWith(Controller.class)
                .should().dependOnClassesThat(resideInAnyPackage(
                        "com.example.platform..mapper..", "com.baomidou.mybatisplus..")
                        .or(annotatedWith("com.baomidou.mybatisplus.annotation.TableName")))
                .check(PRODUCTION);
    }

    @Test
    protected void servicesAreIndependentOfHttpEntryPoints() {
        noClasses().that().resideInAPackage("..service..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.example.platform.admin..", "com.example.platform.h5..",
                        "jakarta.servlet..", "org.springframework.web..", "org.springframework.http..")
                .allowEmptyShould(true).check(PRODUCTION);
    }
}
