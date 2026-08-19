/*
 * Copyright 2010-2025 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.references

import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.symbols.KaAdditionalKDocResolutionProvider
import org.jetbrains.kotlin.analysis.api.symbols.KaSymbol
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.psi.KtElement
import org.slf4j.LoggerFactory

/**
 * Adapter class to convert legacy [AdditionalKDocResolutionProvider][org.jetbrains.kotlin.analysis.api.symbols.AdditionalKDocResolutionProvider]
 * to [KaAdditionalKDocResolutionProvider].
 */
internal class KaAdditionalKDocResolutionProviderAdapter : KaAdditionalKDocResolutionProvider {
	private val log = LoggerFactory.getLogger(KaAdditionalKDocResolutionProviderAdapter::class.java)
    override fun resolveKdocFqName(
        analysisSession: KaSession,
        fqName: FqName,
        contextElement: KtElement,
    ): Collection<KaSymbol> {
		log.debug(">>> Entering resolveKdocFqName(analysisSession={},fqName={},contextElement={})", analysisSession, fqName, contextElement)
        @Suppress("DEPRECATION")
		log.debug("<<< Exiting resolveKdocFqName(analysisSession={},fqName={},contextElement={})", analysisSession, fqName, contextElement)
        return org.jetbrains.kotlin.analysis.api.symbols.AdditionalKDocResolutionProvider.resolveKdocFqName(
            analysisSession = analysisSession,
            fqName = fqName,
            contextElement = contextElement,
        )
    }
}
