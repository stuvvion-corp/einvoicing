package org.stuvvion.einvoicing.architecture

import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.junit.AnalyzeClasses
import com.tngtech.archunit.junit.ArchTest
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses

@AnalyzeClasses(packages = ["org.stuvvion.einvoicing"], importOptions = [ImportOption.DoNotIncludeTests::class])
class ArchitectureTest {

    @ArchTest val `el dominio no depende de Spring ni de adaptadores`: ArchRule =
        noClasses().that().resideInAPackage("..domain..")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "..adapter..", "io.r2dbc..", "reactor..")

    @ArchTest val `la aplicacion no depende de adaptadores`: ArchRule =
        noClasses().that().resideInAPackage("..application..")
            .should().dependOnClassesThat().resideInAPackage("..adapter..")

    @ArchTest val `no hay autenticacion propia`: ArchRule =
        noClasses().should().dependOnClassesThat().haveFullyQualifiedName("io.jsonwebtoken.Jwts")
            .because("la identidad es de Management; solo se validan sus tokens")
}
