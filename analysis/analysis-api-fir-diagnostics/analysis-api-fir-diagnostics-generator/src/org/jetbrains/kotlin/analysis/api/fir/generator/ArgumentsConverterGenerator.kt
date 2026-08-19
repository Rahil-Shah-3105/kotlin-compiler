/*
 * Copyright 2010-2022 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.generator

import org.jetbrains.kotlin.fir.checkers.generator.printImports
import org.jetbrains.kotlin.fir.tree.generator.util.writeToFileUsingSmartPrinterIfFileContentChanged
import org.jetbrains.kotlin.generators.util.printCopyright
import org.jetbrains.kotlin.generators.util.printGeneratedMessage
import org.jetbrains.kotlin.utils.SmartPrinter
import org.jetbrains.kotlin.utils.withIndent
import java.io.File
import kotlin.reflect.KClass
import kotlin.reflect.full.createType
import org.slf4j.LoggerFactory

private const val CONVERT_ARGUMENT = "convertArgument"

object ArgumentsConverterGenerator {
	private val log = LoggerFactory.getLogger(ArgumentsConverterGenerator::class.java)
    fun render(file: File, packageName: String) {
		log.debug(">>> Entering render(file={},packageName={})", file, packageName)
        val convertArgumentFunctionCallConversion = HLFunctionCallConversion(
            "$CONVERT_ARGUMENT({0}, firSymbolBuilder)",
            callType = Any::class.createType(nullable = true)
        )
		log.debug("render(file={},packageName={}): callType → {}", file, packageName, callType)
        val convertersMap = FirToKtConversionCreator.getAllConverters(convertArgumentFunctionCallConversion)
        file.writeToFileUsingSmartPrinterIfFileContentChanged { generate(packageName, convertersMap) }
		log.debug("<<< Exiting render(file={},packageName={})", file, packageName)
    }

    private fun SmartPrinter.generate(packageName: String, convertersMap: Map<KClass<*>, HLParameterConversion>) {
		log.debug(">>> Entering generate(packageName={},convertersMap={})", packageName, convertersMap)
        printCopyright()
        println("@file:Suppress(\"UNUSED_PARAMETER\")")
        println()
        println("package $packageName")
        println()
        collectAndPrintImports(convertersMap)
        println()
        printGeneratedMessage()

        generateDispatchingConverter(convertersMap)
        for ([type, converter] in convertersMap) {
            generateSingleConverter(type, converter)
        }
		log.debug("<<< Exiting generate(packageName={},convertersMap={})", packageName, convertersMap)
    }

    private fun SmartPrinter.collectAndPrintImports(convertersMap: Map<KClass<*>, HLParameterConversion>) {
		log.debug(">>> Entering collectAndPrintImports(convertersMap={})", convertersMap)
        val imports = buildList {
            add("org.jetbrains.kotlin.analysis.api.fir.KaSymbolByFirBuilder")
            add("org.jetbrains.kotlin.analysis.api.fir.KaFirSession")
            convertersMap.values.flatMapTo(this) { it.importsToAdd }
            convertersMap.keys.mapNotNullTo(this) { it.qualifiedName }
        }
        printImports(imports)
		log.debug("<<< Exiting collectAndPrintImports(convertersMap={})", convertersMap)
    }

    private fun SmartPrinter.generateDispatchingConverter(convertersMap: Map<KClass<*>, HLParameterConversion>) {
		log.debug(">>> Entering generateDispatchingConverter(convertersMap={})", convertersMap)
        println("internal fun $CONVERT_ARGUMENT(argument: Any?, analysisSession: KaFirSession): Any? {")
        withIndent {
            println("return $CONVERT_ARGUMENT(argument, analysisSession.firSymbolBuilder)")
        }
        println("}")
        println()

        println("private fun $CONVERT_ARGUMENT(argument: Any?, firSymbolBuilder: KaSymbolByFirBuilder): Any? {")
		log.debug("<<< Exiting generateDispatchingConverter(convertersMap={})", convertersMap)
        withIndent {
            println("return when (argument) {")
            withIndent {
                println("null -> null")
                for (type in convertersMap.keys) {
                    println("is ${type.typeWithStars} -> $CONVERT_ARGUMENT(argument, firSymbolBuilder)")
                }
                println("else -> argument")
            }
            println("}")
        }
        println("}")
        println()
    }

    private fun SmartPrinter.generateSingleConverter(type: KClass<*>, converter: HLParameterConversion) {
		log.debug(">>> Entering generateSingleConverter(type={},converter={})", type, converter)
        println("private fun $CONVERT_ARGUMENT(argument: ${type.typeWithStars}, firSymbolBuilder: KaSymbolByFirBuilder): Any? {")
        withIndent {
            println("return ${converter.convertExpression("argument", ConversionContext(currentIndentLengthInUnits, indentUnitLength))}")
        }
        println("}")
        println()
		log.debug("<<< Exiting generateSingleConverter(type={},converter={})", type, converter)
    }

    private val KClass<*>.typeWithStars: String
        get() = buildString {
            append(simpleName)
            if (typeParameters.isNotEmpty()) {
                append(typeParameters.joinToString(", ", "<", ">") { "*" })
            }
        }
}
