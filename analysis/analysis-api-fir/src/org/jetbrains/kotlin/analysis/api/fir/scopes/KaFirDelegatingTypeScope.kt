/*
 * Copyright 2010-2020 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.scopes

import org.jetbrains.kotlin.analysis.api.fir.KaSymbolByFirBuilder
import org.jetbrains.kotlin.analysis.api.fir.utils.cached
import org.jetbrains.kotlin.analysis.api.lifetime.KaLifetimeToken
import org.jetbrains.kotlin.analysis.api.lifetime.withValidityAssertion
import org.jetbrains.kotlin.analysis.api.scopes.KaTypeScope
import org.jetbrains.kotlin.analysis.api.signatures.KaCallableSignature
import org.jetbrains.kotlin.analysis.api.symbols.KaClassifierSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaConstructorSymbol
import org.jetbrains.kotlin.fir.scopes.FirContainingNamesAwareScope
import org.jetbrains.kotlin.name.Name
import org.slf4j.LoggerFactory

internal open class KaFirDelegatingTypeScope(
    val firScope: FirContainingNamesAwareScope,
    private val builder: KaSymbolByFirBuilder,
) : KaTypeScope {
	private val log = LoggerFactory.getLogger(KaFirDelegatingTypeScope::class.java)
    override val token: KaLifetimeToken get() = builder.token

    private val allNamesCached by cached {
        getPossibleCallableNames() + getPossibleClassifierNames()
    }

    override fun getAllPossibleNames(): Set<Name> = withValidityAssertion { allNamesCached }

    override fun getPossibleCallableNames(): Set<Name> = withValidityAssertion {
		log.debug(">>> Entering getPossibleCallableNames()")
        firScope.getCallableNames()
		log.debug("<<< Exiting getPossibleCallableNames()")
    }

    override fun getPossibleClassifierNames(): Set<Name> = withValidityAssertion {
		log.debug(">>> Entering getPossibleClassifierNames()")
        firScope.getClassifierNames()
		log.debug("<<< Exiting getPossibleClassifierNames()")
    }

    override fun getCallableSignatures(nameFilter: (Name) -> Boolean): Sequence<KaCallableSignature<*>> = withValidityAssertion {
		log.debug(">>> Entering getCallableSignatures(nameFilter={})", nameFilter)
        firScope.getCallableSignatures(getPossibleCallableNames().filter(nameFilter), builder)
		log.debug("<<< Exiting getCallableSignatures(nameFilter={})", nameFilter)
    }

    override fun getCallableSignatures(names: Collection<Name>): Sequence<KaCallableSignature<*>> = withValidityAssertion {
        firScope.getCallableSignatures(names, builder)
    }

    override fun getClassifierSymbols(nameFilter: (Name) -> Boolean): Sequence<KaClassifierSymbol> = withValidityAssertion {
		log.debug(">>> Entering getClassifierSymbols(nameFilter={})", nameFilter)
        firScope.getClassifierSymbols(getPossibleClassifierNames().filter(nameFilter), builder)
		log.debug("<<< Exiting getClassifierSymbols(nameFilter={})", nameFilter)
    }

    override fun getClassifierSymbols(names: Collection<Name>): Sequence<KaClassifierSymbol> = withValidityAssertion {
        firScope.getClassifierSymbols(names, builder)
    }

    override fun getConstructors(): Sequence<KaConstructorSymbol> = withValidityAssertion {
		log.debug(">>> Entering getConstructors()")
        firScope.getConstructors(builder)
		log.debug("<<< Exiting getConstructors()")
    }

    override fun mayContainName(name: Name): Boolean = withValidityAssertion {
		log.debug(">>> Entering mayContainName(name={})", name)
        name in getAllPossibleNames()
		log.debug("<<< Exiting mayContainName(name={})", name)
    }
}
