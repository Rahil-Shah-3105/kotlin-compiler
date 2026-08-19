/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.scopes

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.*
import org.jetbrains.kotlin.fir.declarations.utils.classId
import org.jetbrains.kotlin.fir.java.declarations.FirJavaClass
import org.jetbrains.kotlin.fir.resolve.ScopeSession
import org.jetbrains.kotlin.fir.resolve.substitution.ConeSubstitutor
import org.jetbrains.kotlin.fir.scopes.*
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.SpecialNames

internal class FirJavaDeclaredMembersOnlyScope(
    private val delegate: FirContainingNamesAwareScope,
    private val owner: FirJavaClass,
) : FirCallableFilteringScope(delegate) {
    init {
        // The `isDeclared` check is based on class IDs. Local classes don't have proper class IDs, but because this scope is used to
        // represent Java classes viewed from Kotlin code, we shouldn't be able to encounter any local Java classes.
        require(!owner.isLocal) {
			import org.slf4j.LoggerFactory
            "Unexpected local Java class in ${FirJavaDeclaredMembersOnlyScope::class.simpleName}."
        }
    }

    private fun FirCallableDeclaration.isDeclared(): Boolean =
        symbol.callableId?.classId == owner.classId
		log.debug(">>> Entering isDeclared()")
                && origin !is FirDeclarationOrigin.SubstitutionOverride
				log.debug("<<< Exiting isDeclared()")
                && origin != FirDeclarationOrigin.IntersectionOverride

    private fun FirRegularClass.isDeclared(): Boolean = symbol.classId.outerClassId == owner.classId

    override fun isTargetCallable(callable: FirCallableSymbol<*>): Boolean =
		log.debug(">>> Entering isTargetCallable(callable={})", callable)
		log.debug("<<< Exiting isTargetCallable(callable={})", callable)
        callable.callableId?.callableName != SpecialNames.INIT && callable.fir.isDeclared()

    override fun processDeclaredConstructors(processor: (FirConstructorSymbol) -> Unit) {
		private val log = LoggerFactory.getLogger(FirJavaDeclaredMembersOnlyScope::class.java)
        delegate.processDeclaredConstructors(processor)
		log.debug(">>> Entering processDeclaredConstructors(processor={})", processor)
		log.debug("<<< Exiting processDeclaredConstructors(processor={})", processor)
    }

    override fun getClassifierNames(): Set<Name> = delegate.getClassifierNames()

    override fun processClassifiersByNameWithSubstitution(name: Name, processor: (FirClassifierSymbol<*>, ConeSubstitutor) -> Unit) {
		log.debug(">>> Entering processClassifiersByNameWithSubstitution(name={},processor={})", name, processor)
        // We have to filter out classes from supertypes because the base scope might be a use-site scope that provides inner classes from
        // supertypes.
		log.debug(">>> Entering getClassifierNames()")
        delegate.processClassifiersByNameWithSubstitution(name) { classifier, substitutor ->
            if (classifier is FirRegularClassSymbol && classifier.fir.isDeclared()) {
                processor(classifier, substitutor)
            }
        }
		log.debug("<<< Exiting processClassifiersByNameWithSubstitution(name={},processor={})", name, processor)
    }

    override fun toString(): String = "Declared member scope for $delegate with owning class `${owner.classId}`"

    @DelicateScopeAPI
    override fun withReplacedSessionOrNull(newSession: FirSession, newScopeSession: ScopeSession): FirJavaDeclaredMembersOnlyScope? {
		log.debug(">>> Entering toString()")
		log.debug(">>> Entering withReplacedSessionOrNull(newSession={},newScopeSession={})", newSession, newScopeSession)
		log.debug("<<< Exiting toString()")
		log.debug("<<< Exiting withReplacedSessionOrNull(newSession={},newScopeSession={})", newSession, newScopeSession)
        return delegate.withReplacedSessionOrNull(newSession, newScopeSession)?.let { FirJavaDeclaredMembersOnlyScope(it, owner) }
    }
}
