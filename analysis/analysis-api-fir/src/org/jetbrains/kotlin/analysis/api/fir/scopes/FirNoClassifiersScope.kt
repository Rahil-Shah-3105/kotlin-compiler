/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.scopes

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.resolve.ScopeSession
import org.jetbrains.kotlin.fir.resolve.substitution.ConeSubstitutor
import org.jetbrains.kotlin.fir.scopes.DelicateScopeAPI
import org.jetbrains.kotlin.fir.scopes.FirContainingNamesAwareScope
import org.jetbrains.kotlin.fir.scopes.FirDelegatingContainingNamesAwareScope
import org.jetbrains.kotlin.fir.symbols.impl.FirClassifierSymbol
import org.jetbrains.kotlin.name.Name
import org.slf4j.LoggerFactory

internal class FirNoClassifiersScope(delegate: FirContainingNamesAwareScope) : FirDelegatingContainingNamesAwareScope(delegate) {
	private val log = LoggerFactory.getLogger(FirNoClassifiersScope::class.java)
    override fun getClassifierNames(): Set<Name> = emptySet()

    override fun processClassifiersByNameWithSubstitution(name: Name, processor: (FirClassifierSymbol<*>, ConeSubstitutor) -> Unit) {
	log.debug(">>> Entering processClassifiersByNameWithSubstitution(name={},processor={})", name, processor)
	log.debug(">>> Entering getClassifierNames()")
    }

    @DelicateScopeAPI
    override fun withReplacedSessionOrNull(newSession: FirSession, newScopeSession: ScopeSession): FirNoClassifiersScope? {
		log.debug(">>> Entering withReplacedSessionOrNull(newSession={},newScopeSession={})", newSession, newScopeSession)
		log.debug("<<< Exiting withReplacedSessionOrNull(newSession={},newScopeSession={})", newSession, newScopeSession)
        return delegate.withReplacedSessionOrNull(newSession, newScopeSession)?.let { FirNoClassifiersScope(it) }
    }

    val delegateScope: FirContainingNamesAwareScope = delegate
}
