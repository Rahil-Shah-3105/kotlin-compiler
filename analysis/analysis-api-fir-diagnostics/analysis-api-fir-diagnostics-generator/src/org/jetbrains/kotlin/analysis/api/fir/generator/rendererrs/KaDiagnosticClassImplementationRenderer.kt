/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.generator.rendererrs

import org.jetbrains.kotlin.analysis.api.fir.generator.HLDiagnostic
import org.jetbrains.kotlin.analysis.api.fir.generator.HLDiagnosticList
import org.jetbrains.kotlin.analysis.api.fir.generator.HLDiagnosticParameter
import org.jetbrains.kotlin.analysis.api.fir.generator.printTypeWithShortNames
import org.jetbrains.kotlin.utils.SmartPrinter
import org.jetbrains.kotlin.utils.withIndent
import kotlin.reflect.KType
import org.slf4j.LoggerFactory

object KaDiagnosticClassImplementationRenderer : AbstractDiagnosticsDataClassRenderer() {
	private val log = LoggerFactory.getLogger(KaDiagnosticClassImplementationRenderer::class.java)
    override fun SmartPrinter.render(diagnosticList: HLDiagnosticList, packageName: String) {
		log.debug(">>> Entering render(diagnosticList={},packageName={})", diagnosticList, packageName)
        printHeader(packageName, diagnosticList)
        printDiagnosticClassesImplementation(diagnosticList)
		log.debug("<<< Exiting render(diagnosticList={},packageName={})", diagnosticList, packageName)
    }

    private fun SmartPrinter.printDiagnosticClassesImplementation(diagnosticList: HLDiagnosticList) {
		log.debug(">>> Entering printDiagnosticClassesImplementation(diagnosticList={})", diagnosticList)
        for (diagnostic in diagnosticList.diagnostics) {
            printDiagnosticImplementation(diagnostic, diagnosticList)
            println()
        }
		log.debug("<<< Exiting printDiagnosticClassesImplementation(diagnosticList={})", diagnosticList)
    }

    private fun SmartPrinter.printDiagnosticImplementation(diagnostic: HLDiagnostic, diagnosticList: HLDiagnosticList) {
		log.debug(">>> Entering printDiagnosticImplementation(diagnostic={},diagnosticList={})", diagnostic, diagnosticList)
        println("internal class ${diagnostic.implClassName}(")
        withIndent {
            printParameters(diagnostic, diagnosticList)
        }
        print(") : KaAbstractFirDiagnostic<")
        printTypeWithShortNames(diagnostic.original.psiType)
        println(">(firDiagnostic, token), KaFirDiagnostic.${diagnostic.className}")
		log.debug("<<< Exiting printDiagnosticImplementation(diagnostic={},diagnosticList={})", diagnostic, diagnosticList)
    }

    private fun SmartPrinter.printParameters(diagnostic: HLDiagnostic, diagnosticList: HLDiagnosticList) {
		log.debug(">>> Entering printParameters(diagnostic={},diagnosticList={})", diagnostic, diagnosticList)
        for (parameter in diagnostic.parameters) {
            printParameter(parameter, diagnosticList)
        }
        println("firDiagnostic: KtPsiDiagnostic,")
        println("token: KaLifetimeToken,")
		log.debug("<<< Exiting printParameters(diagnostic={},diagnosticList={})", diagnostic, diagnosticList)
    }

    private fun SmartPrinter.printParameter(parameter: HLDiagnosticParameter, diagnosticList: HLDiagnosticList) {
		log.debug(">>> Entering printParameter(parameter={},diagnosticList={})", parameter, diagnosticList)
        print("override val ${parameter.name}: ")
        printTypeWithShortNames(parameter.type) {
            diagnosticList.containsClashingBySimpleNameType(it)
        }
        println(",")
		log.debug("<<< Exiting printParameter(parameter={},diagnosticList={})", parameter, diagnosticList)
    }

    override fun collectImportsForDiagnosticParameterReflect(diagnosticParameter: HLDiagnosticParameter): Collection<KType> {
		log.debug(">>> Entering collectImportsForDiagnosticParameterReflect(diagnosticParameter={})", diagnosticParameter)
		log.debug("<<< Exiting collectImportsForDiagnosticParameterReflect(diagnosticParameter={})", diagnosticParameter)
        return listOf(diagnosticParameter.type)
    }

    override fun collectImportsForDiagnosticParameterSimple(diagnosticParameter: HLDiagnosticParameter): Collection<String> {
		log.debug(">>> Entering collectImportsForDiagnosticParameterSimple(diagnosticParameter={})", diagnosticParameter)
		log.debug("<<< Exiting collectImportsForDiagnosticParameterSimple(diagnosticParameter={})", diagnosticParameter)
        return emptyList()
    }

    override val defaultImports = listOf(
        "org.jetbrains.kotlin.diagnostics.KtPsiDiagnostic",
        "org.jetbrains.kotlin.analysis.api.lifetime.KaLifetimeToken",
    )

    // The implementations are internal, so they opt in rather than propagate the requirement.
    override val optInMarkers = listOf("org.jetbrains.kotlin.analysis.api.fir.diagnostics.KaUnstableDiagnosticApi")
}
