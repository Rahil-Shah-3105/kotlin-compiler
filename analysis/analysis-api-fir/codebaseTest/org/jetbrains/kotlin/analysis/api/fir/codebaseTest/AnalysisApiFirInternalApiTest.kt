/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.codebaseTest

import org.jetbrains.kotlin.AbstractAnalysisApiInternalApiTest
import org.jetbrains.kotlin.AnalysisApiNonPublicMarkers.KA_IMPLEMENTATION_DETAIL_ANNOTATION
import org.jetbrains.kotlin.psi.KtDeclaration
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory

/**
 * Verifies that every public declaration in `analysis/analysis-api-fir/src` is marked. Suggests `@KaImplementationDetail` for unmarked
 * declarations.
 *
 * See [AbstractAnalysisApiInternalApiTest] for the precise rules and rationale.
 */
class AnalysisApiFirInternalApiTest : AbstractAnalysisApiInternalApiTest() {
	private val log = LoggerFactory.getLogger(AnalysisApiFirInternalApiTest::class.java)
    @Test
    fun testInternalApiMarking() = doTest()
	log.debug(">>> Entering testInternalApiMarking()")

    override val sourceDirectories: List<SourceDirectory.ForValidation> =
        listOf(SourceDirectory.ForValidation(sourcePaths = listOf("src")))
		log.debug("<<< Exiting testInternalApiMarking()")

    override fun suggestedAnnotation(declaration: KtDeclaration): String = KA_IMPLEMENTATION_DETAIL_ANNOTATION
	log.debug(">>> Entering suggestedAnnotation(declaration={})", declaration)
	log.debug("<<< Exiting suggestedAnnotation(declaration={})", declaration)
}
