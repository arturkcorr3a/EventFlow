package br.pucrs.eventflow.checkout;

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

  static final String BASE = "br.pucrs.eventflow.checkout";

  private static final String API = BASE + ".api..";
  private static final String APPLICATION = BASE + ".application..";
  private static final String DOMAIN = BASE + ".domain..";
  private static final String PERSISTENCE = BASE + ".persistence..";
  private static final String MESSAGING = BASE + ".messaging..";
  private static final String WORKERS = BASE + ".workers..";
  private static final String CONFIG = BASE + ".config..";
  private static final String INVENTARIO = BASE + ".inventario..";
  private static final String GATEWAY_PAGAMENTO = BASE + ".gatewaypagamento..";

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

  /** The HTTP client of the Inventário is an adapter like the others (US-27, design D8). */
  @ArchTest
  static final ArchRule inventarioClientDoesNotDependOnOtherAdapters =
      noClasses()
          .that()
          .resideInAPackage(INVENTARIO)
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(API, PERSISTENCE, MESSAGING, WORKERS)
          .allowEmptyShould(true);

  /** The HTTP client of the payment gateway is an adapter like the others (US-30, design D12). */
  @ArchTest
  static final ArchRule gatewayPagamentoClientDoesNotDependOnOtherAdapters =
      noClasses()
          .that()
          .resideInAPackage(GATEWAY_PAGAMENTO)
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(API, PERSISTENCE, MESSAGING, WORKERS, INVENTARIO)
          .allowEmptyShould(true);
}
