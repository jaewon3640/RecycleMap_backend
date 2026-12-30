package com.example.RecycleProject;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;

import java.util.Set;
import java.util.TreeSet;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 모듈 경계 규칙. 모듈 = 루트 패키지 바로 아래의 패키지(auth, region, catalog, company, manifest, dispatch, settlement, scale, discrepancy, tracking, outbox, common).
 * 모듈의 최상위 패키지에 있는 클래스만 공개이고, {@code <module>.internal} 은 그 모듈만 쓴다.
 */
@AnalyzeClasses(packages = ArchitectureTest.ROOT, importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    static final String ROOT = "com.example.RecycleProject";

    /** common 도 하나의 slice 다. 즉 common 이 기능 모듈을 참조하면 순환으로 잡힌다. */
    @ArchTest
    static final ArchRule modulesAreFreeOfCycles =
            slices().matching("..RecycleProject.(*)..").should().beFreeOfCycles();

    @ArchTest
    static final ArchRule internalPackagesArePrivateToTheirModule =
            classes().should(notAccessInternalsOfOtherModules());

    @ArchTest
    static final ArchRule commonDoesNotDependOnFeatureModules =
            classes().that().resideInAPackage(ROOT + ".common..")
                    .should().onlyDependOnClassesThat(DescribedPredicate.describe("are in common or outside the project",
                            c -> !c.getPackageName().startsWith(ROOT) || module(c).equals("common")));

    /** 배차 알고리즘은 순수 Java 다: Spring · JPA · 프로젝트의 다른 패키지를 모른다 (implementation-plan §5-2). */
    @ArchTest
    static final ArchRule dispatchAlgorithmIsPureJava =
            classes().that().resideInAPackage(ROOT + ".dispatch.internal.algorithm..")
                    .should().onlyDependOnClassesThat(DescribedPredicate.describe("are in java.* or the algorithm package",
                            c -> c.getPackageName().startsWith("java.") || c.isPrimitive()
                                    || c.getPackageName().startsWith(ROOT + ".dispatch.internal.algorithm")));

    /**
     * 배차 모듈은 인계서를 manifestPort(ManifestDispatchPort)와 그 값 타입으로만 다룬다 (w4 계약 §2, implementation-plan §5 DoD).
     * internal 접근 금지 규칙보다 좁다: manifest 의 다른 공개 클래스가 생겨도 배차는 쓰지 못한다.
     */
    @ArchTest
    static final ArchRule dispatchUsesManifestOnlyThroughPort =
            classes().that().resideInAPackage(ROOT + ".dispatch..")
                    .should().onlyDependOnClassesThat(DescribedPredicate.describe(
                            "are outside manifest, or are ManifestDispatchPort and its value types",
                            c -> !module(c).equals("manifest") || Set.of(
                                    ROOT + ".manifest.ManifestDispatchPort",
                                    ROOT + ".manifest.DispatchMembershipPort",   // manifest 가 묻고 dispatch 가 구현 (§4d)
                                    ROOT + ".manifest.ManifestCancelled",        // 취소 이벤트 → 정지점 빼기 (§4d)
                                    ROOT + ".manifest.DispatchableManifest",
                                    ROOT + ".manifest.ManifestSummary",
                                    ROOT + ".manifest.ManifestSummary$CompanyRef",
                                    ROOT + ".manifest.ManifestStatus").contains(c.getName())));

    /** 정산 모듈은 인계서 · 계근을 ManifestSettlementPort 와 그 값 타입으로만 읽는다 (w5 계약 §0, implementation-plan §6). */
    @ArchTest
    static final ArchRule settlementUsesManifestOnlyThroughPort =
            classes().that().resideInAPackage(ROOT + ".settlement..")
                    .should().onlyDependOnClassesThat(DescribedPredicate.describe(
                            "are outside manifest, or are ManifestSettlementPort and its value type",
                            c -> !module(c).equals("manifest") || Set.of(
                                    ROOT + ".manifest.ManifestSettlementPort",
                                    ROOT + ".manifest.ProcessedManifest").contains(c.getName())));

    /** 계근기 모듈은 인계서 · 배차를 ManifestWeighingPort · VehicleDispatchPort 와 그 값 타입으로만 다룬다 (mqtt 계약 §1). */
    @ArchTest
    static final ArchRule scaleUsesManifestAndDispatchOnlyThroughPorts =
            classes().that().resideInAPackage(ROOT + ".scale..")
                    .should().onlyDependOnClassesThat(DescribedPredicate.describe(
                            "are outside manifest and dispatch, or are the weighing ports and their value types",
                            c -> !Set.of("manifest", "dispatch").contains(module(c)) || Set.of(
                                    ROOT + ".manifest.ManifestWeighingPort",
                                    ROOT + ".manifest.ManifestDetailView",
                                    ROOT + ".manifest.ManifestStatus",
                                    ROOT + ".manifest.ManifestSummary",
                                    ROOT + ".manifest.ScaleWeighing",
                                    ROOT + ".manifest.WeighableManifest",
                                    ROOT + ".manifest.WeighedShare",
                                    ROOT + ".dispatch.VehicleDispatchPort",
                                    ROOT + ".dispatch.VehicleDispatchPort$VehicleRef").contains(c.getName())));

    /** 계근 대사 모듈은 인계서 · 정산을 ManifestDiscrepancyPort · SettlementAdjustPort 와 그 값 타입으로만 다룬다 (w6 계약 §0, §4). */
    @ArchTest
    static final ArchRule discrepancyUsesManifestAndSettlementOnlyThroughPorts =
            classes().that().resideInAPackage(ROOT + ".discrepancy..")
                    .should().onlyDependOnClassesThat(DescribedPredicate.describe(
                            "are outside manifest and settlement, or are the two ports and their value types",
                            c -> !Set.of("manifest", "settlement").contains(module(c)) || Set.of(
                                    ROOT + ".manifest.ManifestDiscrepancyPort",
                                    ROOT + ".manifest.WeighedManifest",
                                    ROOT + ".settlement.SettlementAdjustPort",
                                    ROOT + ".settlement.SettledCharge").contains(c.getName())));

    /** 위치추적 모듈은 차량 · 배차를 TrackingDispatchPort 로만, 인계서는 상태 값으로만 안다 (w7 계약 §0). 인계서 이벤트는 outbox 의 공개 타입으로 받는다. */
    @ArchTest
    static final ArchRule trackingUsesDispatchOnlyThroughPort =
            classes().that().resideInAPackage(ROOT + ".tracking..")
                    .should().onlyDependOnClassesThat(DescribedPredicate.describe(
                            "are outside manifest and dispatch, or are TrackingDispatchPort and its value types",
                            c -> !Set.of("manifest", "dispatch").contains(module(c)) || c.getName().startsWith(ROOT + ".dispatch.TrackingDispatchPort")
                                    || Set.of(ROOT + ".manifest.ManifestStatus", ROOT + ".dispatch.DispatchStatus").contains(c.getName())));

    /** 불일치 판정은 순수 Java 다: Spring · DB 없이 경계값을 검사하고, 저장된 숫자만으로 다시 계산할 수 있다. */
    @ArchTest
    static final ArchRule discrepancyJudgementIsPureJava =
            classes().that().resideInAPackage(ROOT + ".discrepancy.internal.judgement..")
                    .should().onlyDependOnClassesThat(DescribedPredicate.describe("are in java.* or the judgement package",
                            c -> c.getPackageName().startsWith("java.") || c.isPrimitive()
                                    || c.getPackageName().startsWith(ROOT + ".discrepancy.internal.judgement")));

    /**
     * 포트를 거치지 않고 모듈 경계를 넘는 JPA 연관관계 목록. 예외로 숨기지 않고 여기에 그대로 적는다.
     * 새로 생기면 실패하고, 없앴다면 이 목록에서도 지운다.
     */
    @ArchTest
    static void entityAssociationsAcrossModulesAreListed(JavaClasses classes) {
        Set<String> found = new TreeSet<>();
        for (JavaClass c : classes) {
            for (JavaField field : c.getFields()) {
                boolean association = field.isAnnotatedWith(ManyToOne.class) || field.isAnnotatedWith(OneToOne.class)
                        || field.isAnnotatedWith(OneToMany.class) || field.isAnnotatedWith(ManyToMany.class);
                if (!association) continue;
                field.getAllInvolvedRawTypes().stream()
                        .filter(t -> t.getPackageName().startsWith(ROOT) && !module(t).equals(module(c)))
                        .forEach(t -> found.add(c.getSimpleName() + "." + field.getName() + " -> " + module(t) + "." + t.getSimpleName()));
            }
        }
        assertThat(found).containsExactlyInAnyOrder(
                "User.region -> region.Region");
    }

    private static ArchCondition<JavaClass> notAccessInternalsOfOtherModules() {
        return new ArchCondition<>("not access the internal package of another module") {
            @Override
            public void check(JavaClass origin, ConditionEvents events) {
                for (Dependency dependency : origin.getDirectDependenciesFromSelf()) {
                    JavaClass target = dependency.getTargetClass();
                    String targetModule = module(target);
                    boolean internal = (target.getPackageName() + ".").startsWith(ROOT + "." + targetModule + ".internal.");
                    if (internal && !targetModule.equals(module(origin))) {
                        events.add(SimpleConditionEvent.violated(dependency, dependency.getDescription()));
                    }
                }
            }
        };
    }

    /** 루트 패키지 바로 아래 패키지 이름. 루트 자체나 프로젝트 밖의 클래스는 빈 문자열. */
    private static String module(JavaClass c) {
        String pkg = c.getPackageName();
        if (!pkg.startsWith(ROOT + ".")) return "";
        return pkg.substring(ROOT.length() + 1).split("\\.")[0];
    }
}
