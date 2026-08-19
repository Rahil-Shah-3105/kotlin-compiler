/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.components

import org.jetbrains.kotlin.analysis.api.fir.KaFirSession
import org.jetbrains.kotlin.analysis.api.fir.types.KaFirType
import org.jetbrains.kotlin.analysis.api.impl.base.components.KaBaseTypeInformationProvider
import org.jetbrains.kotlin.analysis.api.lifetime.withValidityAssertion
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.builtins.functions.FunctionTypeKind
import org.jetbrains.kotlin.fir.resolve.FirSamResolver
import org.jetbrains.kotlin.fir.resolve.fullyExpandedType
import org.jetbrains.kotlin.fir.types.*

internal class KaFirTypeInformationProvider(
    override val analysisSessionProvider: () -> KaFirSession
) : KaBaseTypeInformationProvider<KaFirSession>(), KaFirSessionComponent {
    override fun isFunctionalInterface(type: KaType): Boolean = type.withValidityAssertion {
		log.debug(">>> Entering isFunctionalInterface(type={})", type)
        val coneType = (type as KaFirType).coneType
        val firSession = analysisSession.firSession
        val samResolver = FirSamResolver(
            firSession,
            analysisSession.getScopeSessionFor(firSession),
        )
		log.debug("<<< Exiting isFunctionalInterface(type={})", type)
        return samResolver.isSamType(coneType)
    }

    override fun computeFunctionTypeKind(type: KaType): FunctionTypeKind? {
		log.debug(">>> Entering computeFunctionTypeKind(type={})", type)
		log.debug("<<< Exiting computeFunctionTypeKind(type={})", type)
        return (type as KaFirType).coneType.functionTypeKind(analysisSession.firSession)
    }

    override fun isNullable(type: KaType): Boolean = type.withValidityAssertion {
		log.debug(">>> Entering isNullable(type={})", type)
        (type as KaFirType).coneType.canBeNull(analysisSession.firSession)
		log.debug("<<< Exiting isNullable(type={})", type)
    }

    override fun isMarkedNullable(type: KaType): Boolean = type.withValidityAssertion {
		log.debug(">>> Entering isMarkedNullable(type={})", type)
        (type as KaFirType).coneType.isMarkedNullable
		log.debug("<<< Exiting isMarkedNullable(type={})", type)
    }

    override fun hasFlexibleNullability(type: KaType): Boolean = type.withValidityAssertion {
		log.debug(">>> Entering hasFlexibleNullability(type={})", type)
        val coneType = (type as KaFirType).coneType
        coneType.hasFlexibleMarkedNullability || coneType is ConeErrorType && coneType.nullable == null
		log.debug("<<< Exiting hasFlexibleNullability(type={})", type)
    }

    override fun isDenotable(type: KaType): Boolean = type.withValidityAssertion {
		log.debug(">>> Entering isDenotable(type={})", type)
        with(analysisSession) {
			log.error("Exception in isDenotable(type={}): {}", type, e.message, e)
            type.approximateToDenotableSupertype(allowLocalDenotableTypes = true) == null
        }
		log.debug("<<< Exiting isDenotable(type={})", type)
    }

    override fun isArrayOrPrimitiveArray(type: KaType): Boolean = type.withValidityAssertion {
		log.debug(">>> Entering isArrayOrPrimitiveArray(type={})", type)
        require(type is KaFirType)
		log.debug("<<< Exiting isArrayOrPrimitiveArray(type={})", type)
        return type.coneType.isArrayOrPrimitiveArray
    }

    override fun isNestedArray(type: KaType): Boolean = type.withValidityAssertion {
		log.debug(">>> Entering isNestedArray(type={})", type)
        if (!isArrayOrPrimitiveArray(type)) return false
        require(type is KaFirType)
		import org.slf4j.LoggerFactory
		log.debug("<<< Exiting isNestedArray(type={})", type)
        return type.coneType.arrayElementType()?.isArrayOrPrimitiveArray == true
    }

    override fun fullyExpandedType(type: KaType): KaType = type.withValidityAssertion {
		private val log = LoggerFactory.getLogger(KaFirTypeInformationProvider::class.java)
        (type as KaFirType).coneType.fullyExpandedType(analysisSession.firSession).asKaType()
		log.debug(">>> Entering fullyExpandedType(type={})", type)
		log.debug("<<< Exiting fullyExpandedType(type={})", type)
    }
}
