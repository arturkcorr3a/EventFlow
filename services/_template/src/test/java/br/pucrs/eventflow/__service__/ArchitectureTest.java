package br.pucrs.eventflow.__service__;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Dependency rules between the service layers (design D3 of US-11). */
@AnalyzeClasses(
    packages = ArchitectureTest.BASE,
    importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

  static final String BASE = "br.pucrs.eventflow.__service__";

  private static final String API = BASE + ".api..";
  private static final String APPLICATION = BASE + ".application..";
  private static final String DOMAIN = BASE + ".domain..";
  private static final String PERSISTENCE = BASE + ".persistence..";
  private static final String MESSAGING = BASE + ".messaging..";
  private static final String WORKERS = BASE + ".workers..";
  private static final String CONFIG = BASE + ".config..";

  @ArchTest
  static final ArchRule domainIsPlainJava =
      noClasses()
          .that()
          .resideInAPackage(DOMAIN)
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "org.springframework..",
              "jakarta.persistence..",
              API,
              APPLICATION,
              PERSISTENCE,
              MESSAGING,
              WORKERS,
              CONFIG)
          .allowEmptyShould(true);

  @ArchTest
  static final ArchRule useCasesDependOnlyOnDomain =
      noClasses()
          .that()
          .resideInAPackage(APPLICATION)
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(API, PERSISTENCE, MESSAGING, WORKERS, CONFIG)
          .allowEmptyShould(true);

  @ArchTest
  static final ArchRule apiDoesNotDependOnOtherAdapters =
      noClasses()
          .that()
          .resideInAPackage(API)
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(PERSISTENCE, MESSAGING, WORKERS)
          .allowEmptyShould(true);

  @ArchTest
  static final ArchRule persistenceDoesNotDependOnOtherAdapters =
      noClasses()
          .that()
          .resideInAPackage(PERSISTENCE)
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(API, MESSAGING, WORKERS)
          .allowEmptyShould(true);

  @ArchTest
  static final ArchRule messagingDoesNotDependOnOtherAdapters =
      noClasses()
          .that()
          .resideInAPackage(MESSAGING)
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(API, PERSISTENCE, WORKERS)
          .allowEmptyShould(true);

  @ArchTest
  static final ArchRule workersDoNotDependOnOtherAdapters =
      noClasses()
          .that()
          .resideInAPackage(WORKERS)
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(API, PERSISTENCE, MESSAGING)
          .allowEmptyShould(true);
}
