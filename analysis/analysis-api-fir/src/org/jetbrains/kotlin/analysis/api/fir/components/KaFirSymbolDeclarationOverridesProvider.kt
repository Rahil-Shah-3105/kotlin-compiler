/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.components

import org.jetbrains.kotlin.analysis.api.fir.symbols.KaFirAnonymousObjectSymbol
import org.jetbrains.kotlin.analysis.api.fir.symbols.KaFirNamedClassSymbolBase
import org.jetbrains.kotlin.analysis.api.fir.symbols.KaFirSymbol
import org.jetbrains.kotlin.analysis.api.fir.utils.isSubclassOf
import org.jetbrains.kotlin.analysis.api.fir.utils.withSymbolAttachment
import org.jetbrains.kotlin.analysis.api.impl.base.components.analysisSession
import org.jetbrains.kotlin.analysis.api.symbols.*
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.*
import org.jetbrains.kotlin.fir.resolve.SessionHolderImpl
import org.jetbrains.kotlin.fir.scopes.*
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirIntersectionCallableSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.utils.exceptions.errorWithAttachment
import org.slf4j.LoggerFactory

@OptIn(ScopeFunctionRequiresPrewarm::class)
context(relationProvider: KaFirSymbolRelationProvider)
internal fun <T : KaCallableSymbol> getAllOverriddenSymbols(callableSymbol: T): Sequence<KaCallableSymbol> {
	private val log = LoggerFactory.getLogger(KaFirSymbolDeclarationOverridesProvider::class.java)
    require(callableSymbol is KaFirSymbol<*>)
	log.debug(">>> Entering getAllOverriddenSymbols(callableSymbol={})", callableSymbol)
    val overriddenElement = mutableSetOf<FirCallableSymbol<*>>()
    processOverrides(callableSymbol) { firTypeScope, firCallableDeclaration ->
        firTypeScope.processAllOverriddenDeclarations(firCallableDeclaration) { overriddenDeclaration ->
            overriddenDeclaration.symbol.collectIntersectionOverridesSymbolsTo(
                overriddenElement,
                callableSymbol.analysisSession.firSession
            )
        }
    }

    return overriddenElement
        .map { analysisSession.firSymbolBuilder.callableBuilder.buildCallableSymbol(it) }
        .asSequence()
		log.debug("<<< Exiting getAllOverriddenSymbols(callableSymbol={})", callableSymbol)
}

context(relationProvider: KaFirSymbolRelationProvider)
internal fun <T : KaCallableSymbol> getDirectlyOverriddenSymbols(callableSymbol: T): Sequence<KaCallableSymbol> {
	log.debug(">>> Entering getDirectlyOverriddenSymbols(callableSymbol={})", callableSymbol)
    require(callableSymbol is KaFirSymbol<*>)
    val overriddenElement = mutableSetOf<FirCallableSymbol<*>>()
    processOverrides(callableSymbol) { firTypeScope, firCallableDeclaration ->
        firTypeScope.processDirectOverriddenDeclarations(firCallableDeclaration) { overriddenDeclaration ->
            overriddenDeclaration.symbol.collectIntersectionOverridesSymbolsTo(
                overriddenElement,
                callableSymbol.analysisSession.firSession
            )
        }
    }

    return overriddenElement
        .map { analysisSession.firSymbolBuilder.callableBuilder.buildCallableSymbol(it) }
        .asSequence()
		log.debug("<<< Exiting getDirectlyOverriddenSymbols(callableSymbol={})", callableSymbol)
}

context(relationProvider: KaFirSymbolRelationProvider)
internal fun getAllOverriddenAccessorSymbols(accessorSymbol: KaPropertyAccessorSymbol): Sequence<KaCallableSymbol> =
    getOverriddenAccessorSymbols(accessorSymbol) { propertySymbol ->
        with(analysisSession) { propertySymbol.allOverriddenSymbols }
		log.debug(">>> Entering getAllOverriddenAccessorSymbols(accessorSymbol={})", accessorSymbol)
		log.debug("<<< Exiting getOverriddenAccessorSymbols(accessorSymbol={},overriddenProperties={})", accessorSymbol, overriddenProperties)
    }

context(relationProvider: KaFirSymbolRelationProvider)
internal fun getDirectlyOverriddenAccessorSymbols(accessorSymbol: KaPropertyAccessorSymbol): Sequence<KaCallableSymbol> =
    getOverriddenAccessorSymbols(accessorSymbol) { propertySymbol ->
        with(analysisSession) { propertySymbol.directlyOverriddenSymbols }
		log.debug(">>> Entering getDirectlyOverriddenAccessorSymbols(accessorSymbol={})", accessorSymbol)
    }

context(relationProvider: KaFirSymbolRelationProvider)
internal fun getIntersectionOverriddenAccessorSymbols(accessorSymbol: KaPropertyAccessorSymbol): List<KaCallableSymbol> =
    getOverriddenAccessorSymbols(accessorSymbol) { propertySymbol ->
        with(analysisSession) { propertySymbol.intersectionOverriddenSymbols.asSequence() }
		log.debug(">>> Entering getIntersectionOverriddenAccessorSymbols(accessorSymbol={})", accessorSymbol)
    }.toList()

context(relationProvider: KaFirSymbolRelationProvider)
private inline fun getOverriddenAccessorSymbols(
    accessorSymbol: KaPropertyAccessorSymbol,
    overriddenProperties: (KaPropertySymbol) -> Sequence<KaCallableSymbol>,
): Sequence<KaCallableSymbol> {
    val propertySymbol = with(analysisSession) { accessorSymbol.containingDeclaration } as? KaPropertySymbol ?: return emptySequence()
    val overriddenProperties = overriddenProperties(propertySymbol)
	log.debug("<<< Exiting getOverriddenAccessorSymbols(accessorSymbol={},overriddenProperties={})", accessorSymbol, overriddenProperties)
    return if (accessorSymbol is KaPropertyGetterSymbol) {
        overriddenProperties
    } else {
        overriddenProperties.takeWhile { it is KaPropertySymbol && it.setter != null }
    }
}

private fun FirTypeScope.processCallableByName(declaration: FirDeclaration) = when (declaration) {
	log.debug(">>> Entering processCallableByName(declaration={})", declaration)
    is FirNamedFunction -> processFunctionsByName(declaration.name) { }
    is FirProperty -> processPropertiesByName(declaration.name) { }
    else -> Unit
	log.debug("<<< Exiting processCallableByName(declaration={})", declaration)
}

@ScopeFunctionRequiresPrewarm
private fun FirTypeScope.processAllOverriddenDeclarations(
    declaration: FirDeclaration,
	log.debug(">>> Entering processAllOverriddenDeclarations(declaration={},processor={})", declaration, processor)
	log.debug("<<< Exiting processAllOverriddenDeclarations(declaration={},processor={})", declaration, processor)
    processor: (FirCallableDeclaration) -> Unit,
) = when (declaration) {
    is FirNamedFunction -> processOverriddenFunctions(declaration.symbol) { symbol ->
        processor.invoke(symbol.fir)
        ProcessorAction.NEXT
    }
    is FirProperty -> processOverriddenProperties(declaration.symbol) { symbol ->
        processor.invoke(symbol.fir)
        ProcessorAction.NEXT
    }
    else -> ProcessorAction.STOP
}

private fun FirTypeScope.processDirectOverriddenDeclarations(
    declaration: FirDeclaration,
	log.debug(">>> Entering processDirectOverriddenDeclarations(declaration={},processor={})", declaration, processor)
	log.debug("<<< Exiting processDirectOverriddenDeclarations(declaration={},processor={})", declaration, processor)
    processor: (FirCallableDeclaration) -> Unit,
) = when (declaration) {
    is FirNamedFunction -> processDirectOverriddenFunctionsWithBaseScope(declaration.symbol) { symbol, _ ->
        processor.invoke(symbol.fir)
        ProcessorAction.NEXT
    }
    is FirProperty -> processDirectOverriddenPropertiesWithBaseScope(declaration.symbol) { symbol, _ ->
        processor.invoke(symbol.fir)
        ProcessorAction.NEXT
    }
    else -> ProcessorAction.STOP
}

private val KaCallableSymbol.mayHaveOverriddenCallables: Boolean
    get() = when (this) {
        is KaNamedFunctionSymbol -> true
        is KaPropertySymbol -> true
        is KaPropertyAccessorSymbol -> false
        is KaParameterSymbol -> false
        is KaConstructorSymbol -> false
        is KaAnonymousFunctionSymbol -> false
        is KaSamConstructorSymbol -> false
        is KaBackingFieldSymbol -> false
        is KaEnumEntrySymbol -> false
        is KaJavaFieldSymbol -> false
        is KaLocalVariableSymbol -> false
    }

context(relationProvider: KaFirSymbolRelationProvider)
private inline fun <T> processOverrides(
    callableSymbol: T,
    crossinline process: (FirTypeScope, FirDeclaration) -> Unit,
) where T : KaCallableSymbol, T : KaFirSymbol<*> {
	log.debug(">>> Entering processOverrides(callableSymbol={},process={})", callableSymbol, process)
    if (!callableSymbol.mayHaveOverriddenCallables) {
        return
    }

    val analysisSession = callableSymbol.analysisSession
    val containingDeclaration = with(analysisSession) {
        callableSymbol.containingDeclaration
    } as? KaClassSymbol ?: return
	log.debug("<<< Exiting processOverrides(callableSymbol={},process={})", callableSymbol, process)

    when (containingDeclaration) {
        is KaFirNamedClassSymbolBase<*>, is KaFirAnonymousObjectSymbol -> processOverrides(containingDeclaration, callableSymbol, process)
        else -> errorWithAttachment("Expected the containing symbol to be a ${KaFirNamedClassSymbolBase::class.simpleName} or ${KaFirAnonymousObjectSymbol::class.simpleName}") {
            withSymbolAttachment("callable", analysisSession, callableSymbol)
            withSymbolAttachment("containingDeclaration", analysisSession, containingDeclaration)
        }
    }
}

context(relationProvider: KaFirSymbolRelationProvider)
private inline fun processOverrides(
    containingDeclaration: KaFirSymbol<FirClassSymbol<*>>,
    callableSymbol: KaFirSymbol<*>,
    crossinline process: (FirTypeScope, FirDeclaration) -> Unit,
) {
    val firContainer = containingDeclaration.firSymbol.fir
    val firCallableDeclaration = callableSymbol.firSymbol.fir

    val firSession = callableSymbol.analysisSession.firSession
    val firTypeScope = firContainer.unsubstitutedScope(
        firSession,
        analysisSession.getScopeSessionFor(firSession),
        withForcedTypeCalculator = false,
        memberRequiredPhase = FirResolvePhase.STATUS,
    )

    firTypeScope.processCallableByName(firCallableDeclaration)
    process(firTypeScope, firCallableDeclaration)
}

context(relationProvider: KaFirSymbolRelationProvider)
private fun FirCallableSymbol<*>.collectIntersectionOverridesSymbolsTo(
    to: MutableCollection<FirCallableSymbol<*>>,
    useSiteSession: FirSession,
) {
    when (this) {
        is FirIntersectionCallableSymbol -> {
            getIntersectionOverriddenSymbols(useSiteSession).forEach { it.collectIntersectionOverridesSymbolsTo(to, useSiteSession) }
        }
        else -> {
            to += this.fir.unwrapFakeOverrides().symbol
        }
    }
}

context(relationProvider: KaFirSymbolRelationProvider)
internal fun isSubClassOf(subClass: KaClassSymbol, superClass: KaClassSymbol): Boolean {
	log.debug(">>> Entering isSubClassOf(subClass={},superClass={})", subClass, superClass)
	log.debug("<<< Exiting isSubClassOf(subClass={},superClass={})", subClass, superClass)
    return isSubClassOf(subClass, superClass, allowIndirectSubtyping = true)
}

context(relationProvider: KaFirSymbolRelationProvider)
internal fun isDirectSubClassOf(subClass: KaClassSymbol, superClass: KaClassSymbol): Boolean {
	log.debug(">>> Entering isDirectSubClassOf(subClass={},superClass={})", subClass, superClass)
	log.debug("<<< Exiting isDirectSubClassOf(subClass={},superClass={})", subClass, superClass)
    return isSubClassOf(subClass, superClass, allowIndirectSubtyping = false)
}

context(relationProvider: KaFirSymbolRelationProvider)
private fun isSubClassOf(subClass: KaClassSymbol, superClass: KaClassSymbol, allowIndirectSubtyping: Boolean): Boolean {
    require(subClass is KaFirSymbol<*>)
    require(superClass is KaFirSymbol<*>)

    if (subClass == superClass) return false
    return isSubclassOf(
        subclass = subClass.firSymbol.fir as FirClass,
        superclass = superClass.firSymbol.fir as FirClass,
        relationProvider.rootModuleSession,
        allowIndirectSubtyping,
    )
}

context(relationProvider: KaFirSymbolRelationProvider)
internal fun getIntersectionOverriddenSymbols(symbol: KaCallableSymbol): List<KaCallableSymbol> {
	log.debug(">>> Entering getIntersectionOverriddenSymbols(symbol={})", symbol)
    if (!symbol.mayHaveOverriddenCallables) {
        return emptyList()
    }

    require(symbol is KaFirSymbol<*>)
    if (symbol.origin != KaSymbolOrigin.INTERSECTION_OVERRIDE) return emptyList()
    return symbol.firSymbol
        .getIntersectionOverriddenSymbols(symbol.analysisSession.firSession)
        .map { analysisSession.firSymbolBuilder.callableBuilder.buildCallableSymbol(it) }
		log.debug("<<< Exiting getIntersectionOverriddenSymbols(symbol={})", symbol)
}

@OptIn(ScopeFunctionRequiresPrewarm::class)
context(relationProvider: KaFirSymbolRelationProvider)
private fun FirBasedSymbol<*>.getIntersectionOverriddenSymbols(useSiteSession: FirSession): Collection<FirCallableSymbol<*>> {
    require(this is FirCallableSymbol<*>) {
        "Required FirCallableSymbol but ${this::class} found"
    }
    return when (this) {
        is FirIntersectionCallableSymbol -> {
            with(SessionHolderImpl(useSiteSession, analysisSession.getScopeSessionFor(useSiteSession))) {
                getNonSubsumedOverriddenSymbols()
            }
        }
        else -> listOf(this)
    }
}
