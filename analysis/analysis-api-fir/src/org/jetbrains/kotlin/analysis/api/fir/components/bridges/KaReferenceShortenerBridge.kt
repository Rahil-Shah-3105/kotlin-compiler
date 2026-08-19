/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.components.bridges

import com.intellij.openapi.util.TextRange
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.components.KaReferenceShortener
import org.jetbrains.kotlin.analysis.api.components.ShortenCommand
import org.jetbrains.kotlin.analysis.api.components.ShortenOptions
import org.jetbrains.kotlin.analysis.api.components.ShortenStrategy
import org.jetbrains.kotlin.analysis.api.impl.base.components.KaBaseSessionComponent
import org.jetbrains.kotlin.analysis.api.symbols.KaCallableSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaClassLikeSymbol
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.analysis.api.components.collectPossibleReferenceShortenings as collectPossibleReferenceShorteningsEndpoint
import org.jetbrains.kotlin.analysis.api.components.collectPossibleReferenceShorteningsInElement as collectPossibleReferenceShorteningsInElementEndpoint
import org.slf4j.LoggerFactory

internal class KaReferenceShortenerBridge(
    override val analysisSessionProvider: () -> KaSession,
) : KaBaseSessionComponent<KaSession>(), KaReferenceShortener {
	private val log = LoggerFactory.getLogger(KaReferenceShortenerBridge::class.java)
    override fun collectPossibleReferenceShortenings(
        file: KtFile,
        selection: TextRange,
        shortenOptions: ShortenOptions,
        classShortenStrategy: (KaClassLikeSymbol) -> ShortenStrategy,
        callableShortenStrategy: (KaCallableSymbol) -> ShortenStrategy,
    ): ShortenCommand =
        context(analysisSession) {
			log.debug(">>> Entering collectPossibleReferenceShortenings(file={},selection={},shortenOptions={},classShortenStrategy={},callableShortenStrategy={})", file, selection, shortenOptions, classShortenStrategy, callableShortenStrategy)
            collectPossibleReferenceShorteningsEndpoint(file, selection, shortenOptions, classShortenStrategy, callableShortenStrategy)
			log.debug("<<< Exiting collectPossibleReferenceShortenings(file={},selection={},shortenOptions={},classShortenStrategy={},callableShortenStrategy={})", file, selection, shortenOptions, classShortenStrategy, callableShortenStrategy)
        }

    override fun collectPossibleReferenceShorteningsInElement(
        element: KtElement,
        shortenOptions: ShortenOptions,
        classShortenStrategy: (KaClassLikeSymbol) -> ShortenStrategy,
		log.debug(">>> Entering collectPossibleReferenceShorteningsInElement(element={},shortenOptions={},classShortenStrategy={},callableShortenStrategy={})", element, shortenOptions, classShortenStrategy, callableShortenStrategy)
		log.debug("<<< Exiting collectPossibleReferenceShorteningsInElement(element={},shortenOptions={},classShortenStrategy={},callableShortenStrategy={})", element, shortenOptions, classShortenStrategy, callableShortenStrategy)
        callableShortenStrategy: (KaCallableSymbol) -> ShortenStrategy,
    ): ShortenCommand =
        context(analysisSession) {
            collectPossibleReferenceShorteningsInElementEndpoint(element, shortenOptions, classShortenStrategy, callableShortenStrategy)
        }
}
