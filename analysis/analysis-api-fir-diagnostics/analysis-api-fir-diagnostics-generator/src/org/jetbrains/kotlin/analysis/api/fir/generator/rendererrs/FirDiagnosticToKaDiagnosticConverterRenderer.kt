/*
 * Copyright 2010-2024 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.generator.rendererrs

import org.jetbrains.kotlin.analysis.api.fir.generator.ConversionContext
import org.jetbrains.kotlin.analysis.api.fir.generator.HLDiagnostic
import org.jetbrains.kotlin.analysis.api.fir.generator.HLDiagnosticList
import org.jetbrains.kotlin.analysis.api.fir.generator.HLDiagnosticParameter
import org.jetbrains.kotlin.generators.util.printBlock
import org.jetbrains.kotlin.utils.SmartPrinter
import org.jetbrains.kotlin.utils.withIndent
import java.util.*
import kotlin.math.abs
import kotlin.reflect.KType
import org.slf4j.LoggerFactory

object FirDiagnosticToKaDiagnosticConverterRenderer : AbstractDiagnosticsDataClassRenderer() {
	private val log = LoggerFactory.getLogger(FirDiagnosticToKaDiagnosticConverterRenderer::class.java)
    override fun SmartPrinter.render(diagnosticList: HLDiagnosticList, packageName: String) {
		log.debug(">>> Entering render(diagnosticList={},packageName={})", diagnosticList, packageName)
        printHeader(packageName, diagnosticList)
        printDiagnosticConverter(diagnosticList)
		log.debug("<<< Exiting render(diagnosticList={},packageName={})", diagnosticList, packageName)
    }

    private fun SmartPrinter.printDiagnosticConverter(diagnosticList: HLDiagnosticList) {
		log.debug(">>> Entering printDiagnosticConverter(diagnosticList={})", diagnosticList)
        // Render diagnostics in chunks to help tooling to analyze the file faster
        val diagnosticGroups = diagnosticList.diagnostics.groupByTo(TreeMap()) { abs(it.className.hashCode()) % 200 }.entries
		log.debug("<<< Exiting printDiagnosticConverter(diagnosticList={})", diagnosticList)
        val functionNameTemplate = "addConversions"
        printBlock("internal val KT_DIAGNOSTIC_CONVERTER: KaDiagnosticConverter = KaDiagnosticConverterBuilder.buildConverter") {
            for ([index, _] in diagnosticGroups) {
                println("$functionNameTemplate$index()")
            }
        }

        for ([index, diagnostics] in diagnosticGroups) {
            println()
            printBlock("private fun KaDiagnosticConverterBuilder.$functionNameTemplate$index()") {
                for (diagnostic in diagnostics) {
                    printConverter(diagnostic)
                }
            }
        }
    }

    private fun SmartPrinter.printConverter(diagnostic: HLDiagnostic) {
		log.debug(">>> Entering printConverter(diagnostic={})", diagnostic)
        print("add(${diagnostic.original.containingObjectName}.${diagnostic.original.name}")
        if (diagnostic.severity != null) {
            print(".${diagnostic.severity.name.lowercase()}Factory")
			log.debug("<<< Exiting printConverter(diagnostic={})", diagnostic)
        }
        println(") { firDiagnostic ->")
        withIndent {
            println("${diagnostic.implClassName}(")
            withIndent {
                printDiagnosticParameters(diagnostic)
            }
            println(")")
        }
        println("}")
    }

    private fun SmartPrinter.printDiagnosticParameters(diagnostic: HLDiagnostic) {
		log.debug(">>> Entering printDiagnosticParameters(diagnostic={})", diagnostic)
        printCustomParameters(diagnostic)
        println("firDiagnostic as KtPsiDiagnostic,")
        println("token,")
		log.debug("<<< Exiting printDiagnosticParameters(diagnostic={})", diagnostic)
    }


    private fun SmartPrinter.printCustomParameters(diagnostic: HLDiagnostic) {
		log.debug(">>> Entering printCustomParameters(diagnostic={})", diagnostic)
        diagnostic.parameters.forEach { parameter ->
            printParameter(parameter)
        }
		log.debug("<<< Exiting printCustomParameters(diagnostic={})", diagnostic)
    }

    private fun SmartPrinter.printParameter(parameter: HLDiagnosticParameter) {
		log.debug(">>> Entering printParameter(parameter={})", parameter)
        val expression = parameter.conversion.convertExpression(
            "firDiagnostic.${parameter.originalParameterName}",
            ConversionContext(currentIndentLengthInUnits, indentUnitLength)
        )
        println("$expression,")
		log.debug("<<< Exiting printParameter(parameter={})", parameter)
    }

    override fun collectImportsForDiagnosticParameterReflect(diagnosticParameter: HLDiagnosticParameter): Collection<KType> {
		log.debug(">>> Entering collectImportsForDiagnosticParameterReflect(diagnosticParameter={})", diagnosticParameter)
		log.debug("<<< Exiting collectImportsForDiagnosticParameterReflect(diagnosticParameter={})", diagnosticParameter)
        return emptyList()
    }

    override fun collectImportsForDiagnosticParameterSimple(diagnosticParameter: HLDiagnosticParameter): Collection<String> {
		log.debug(">>> Entering collectImportsForDiagnosticParameterSimple(diagnosticParameter={})", diagnosticParameter)
		log.debug("<<< Exiting collectImportsForDiagnosticParameterSimple(diagnosticParameter={})", diagnosticParameter)
        return diagnosticParameter.importsToAdd
    }

    override val defaultImports = listOf(
        "org.jetbrains.kotlin.diagnostics.KtPsiDiagnostic",
        "org.jetbrains.kotlin.fir.builder.FirSyntaxErrors",
        "org.jetbrains.kotlin.fir.analysis.diagnostics.FirErrors",
        "org.jetbrains.kotlin.fir.analysis.diagnostics.js.FirJsErrors",
        "org.jetbrains.kotlin.fir.analysis.diagnostics.web.common.FirWebCommonErrors",
        "org.jetbrains.kotlin.fir.analysis.diagnostics.jvm.FirJvmErrors",
    )
}
