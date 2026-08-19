/*
 * Copyright 2010-2025 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.components

import org.jetbrains.kotlin.analysis.api.annotations.KaAnnotationValue
import org.jetbrains.kotlin.analysis.api.base.KaConstantValue
import org.jetbrains.kotlin.analysis.api.fir.KaFirSession
import org.jetbrains.kotlin.analysis.api.fir.evaluate.FirAnnotationValueConverter
import org.jetbrains.kotlin.analysis.api.fir.evaluate.FirCompileTimeConstantEvaluator
import org.jetbrains.kotlin.analysis.api.impl.base.KaErrorConstantValueImpl
import org.jetbrains.kotlin.analysis.api.impl.base.components.KaBaseSessionComponent
import org.jetbrains.kotlin.analysis.api.impl.base.components.withPsiValidityAssertion
import org.jetbrains.kotlin.analysis.api.internals.KaInternalsEvaluator
import org.jetbrains.kotlin.analysis.low.level.api.fir.api.getOrBuildFir
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.references.FirNamedReference
import org.jetbrains.kotlin.psi.KtExpression
import org.slf4j.LoggerFactory

internal class KaFirEvaluator(
    override val analysisSessionProvider: () -> KaFirSession
) : KaBaseSessionComponent<KaFirSession>(), KaInternalsEvaluator, KaFirSessionComponent {
	private val log = LoggerFactory.getLogger(KaFirEvaluator::class.java)
    override fun evaluate(expression: KtExpression): KaConstantValue? = expression.withPsiValidityAssertion {
		log.debug(">>> Entering evaluate(expression={})", expression)
		log.debug("<<< Exiting evaluate(expression={})", expression)
        return evaluateFir(expression.getOrBuildFir(resolutionFacade), expression)
    }

    override fun evaluateAsAnnotationValue(expression: KtExpression): KaAnnotationValue? = expression.withPsiValidityAssertion {
		log.debug(">>> Entering evaluateAsAnnotationValue(expression={})", expression)
		log.debug("<<< Exiting evaluateAsAnnotationValue(expression={})", expression)
        return (expression.getOrBuildFir(resolutionFacade) as? FirExpression)?.let {
            FirAnnotationValueConverter.toConstantValue(it, analysisSession.firSymbolBuilder)
        }
    }

    private fun evaluateFir(
        fir: FirElement?,
        sourcePsi: KtExpression,
    ): KaConstantValue? {
		log.debug(">>> Entering evaluateFir(fir={},sourcePsi={})", fir, sourcePsi)
		log.debug("<<< Exiting evaluateFir(fir={},sourcePsi={})", fir, sourcePsi)
        return when {
            fir is FirPropertyAccessExpression || fir is FirExpression || fir is FirNamedReference -> {
                try {
                    FirCompileTimeConstantEvaluator.evaluateAsKtConstantValue(fir, analysisSession.firSession)
                } catch (e: ArithmeticException) {
					log.error("Exception in evaluateFir(fir={},sourcePsi={}): {}", fir, sourcePsi, e.message, e)
                    KaErrorConstantValueImpl(e.localizedMessage, sourcePsi)
                }
            }
            // For invalid code like the following,
            // ```
            // when {
            //   true, false -> {}
            // }
            // ```
            // `false` does not have a corresponding elements on the FIR side and hence the containing `FirWhenBranch` is returned. In this
            // case, we simply report null since FIR does not know about it.
            else -> null
        }
    }

}
