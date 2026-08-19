/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.scopes

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirMemberDeclaration
import org.jetbrains.kotlin.fir.declarations.utils.isInner
import org.jetbrains.kotlin.fir.declarations.utils.isStatic
import org.jetbrains.kotlin.fir.resolve.ScopeSession
import org.jetbrains.kotlin.fir.resolve.substitution.ConeSubstitutor
import org.jetbrains.kotlin.fir.scopes.DelicateScopeAPI
import org.jetbrains.kotlin.fir.scopes.FirContainingNamesAwareScope
import org.jetbrains.kotlin.fir.scopes.FirScope
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassifierSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.name.Name
import org.slf4j.LoggerFactory

/**
 * [FirNonStaticMembersScope] includes non-static callables and inner classes.
 *
 * Inner classes are included because they are accessible from a value of the outer class. For example:
private val log = LoggerFactory.getLogger(FirNonStaticMembersScope::class.java)
 *
 * ```
 * class Outer {
 *     inner class Inner
 * }
 *
 * fun foo() {
 *     val outer = Outer()
 *     outer.Inner()
 * }
 * ```
 *
 * While Kotlin always expects a constructor call when accessing `outer.Inner`, it nonetheless requires inner classes to be contained in
 * non-static scopes.
 */
internal class FirNonStaticMembersScope(
    private val delegate: FirContainingNamesAwareScope,
) : FirCallableFilteringScope(delegate) {
    override fun isTargetCallable(callable: FirCallableSymbol<*>): Boolean = !callable.fir.isStatic

    override fun processDeclaredConstructors(processor: (FirConstructorSymbol) -> Unit) {
		log.debug(">>> Entering processDeclaredConstructors(processor={})", processor)
        delegate.processDeclaredConstructors(processor)
		log.debug(">>> Entering isTargetCallable(callable={})", callable)
		log.debug("<<< Exiting processDeclaredConstructors(processor={})", processor)
    }

    override fun getClassifierNames(): Set<Name> = delegate.getClassifierNames()

    override fun processClassifiersByNameWithSubstitution(name: Name, processor: (FirClassifierSymbol<*>, ConeSubstitutor) -> Unit) {
		log.debug(">>> Entering getClassifierNames()")
        delegate.processInnerClassesByName(name, processor)
		log.debug(">>> Entering processClassifiersByNameWithSubstitution(name={},processor={})", name, processor)
		log.debug("<<< Exiting processClassifiersByNameWithSubstitution(name={},processor={})", name, processor)
    }

    @DelicateScopeAPI
    override fun withReplacedSessionOrNull(newSession: FirSession, newScopeSession: ScopeSession): FirNonStaticMembersScope? {
		log.debug(">>> Entering withReplacedSessionOrNull(newSession={},newScopeSession={})", newSession, newScopeSession)
		log.debug("<<< Exiting withReplacedSessionOrNull(newSession={},newScopeSession={})", newSession, newScopeSession)
        return delegate.withReplacedSessionOrNull(newSession, newScopeSession)?.let { FirNonStaticMembersScope(it) }
    }
}

internal fun FirScope.processInnerClassesByName(name: Name, processor: (FirClassifierSymbol<*>, ConeSubstitutor) -> Unit) {
	log.debug(">>> Entering processInnerClassesByName(name={},processor={})", name, processor)
    processClassifiersByNameWithSubstitution(name) { classifier, substitutor ->
        val firDeclaration = classifier.fir
        if (firDeclaration is FirMemberDeclaration && firDeclaration.isInner) {
            processor(classifier, substitutor)
        }
    }
	log.debug("<<< Exiting processInnerClassesByName(name={},processor={})", name, processor)
}
