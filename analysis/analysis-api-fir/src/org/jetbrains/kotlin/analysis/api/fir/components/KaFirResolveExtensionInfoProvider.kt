/*
 * Copyright 2010-2024 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.components

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import org.jetbrains.kotlin.analysis.api.fir.KaFirSession
import org.jetbrains.kotlin.analysis.api.impl.base.components.KaBaseSessionComponent
import org.jetbrains.kotlin.analysis.api.impl.base.scopes.KaBaseEmptyScope
import org.jetbrains.kotlin.analysis.api.impl.base.scopes.KaBaseScope
import org.jetbrains.kotlin.analysis.api.internals.KaInternalsResolveExtensionInfoProvider
import org.jetbrains.kotlin.analysis.api.lifetime.KaLifetimeToken
import org.jetbrains.kotlin.analysis.api.lifetime.withValidityAssertion
import org.jetbrains.kotlin.analysis.api.scopes.KaScope
import org.jetbrains.kotlin.analysis.api.symbols.*
import org.jetbrains.kotlin.analysis.low.level.api.fir.resolve.extensions.LLFirResolveExtensionTool
import org.jetbrains.kotlin.analysis.low.level.api.fir.resolve.extensions.LLFirResolveExtensionToolDeclarationProvider
import org.jetbrains.kotlin.analysis.low.level.api.fir.resolve.extensions.navigationTargetsProvider
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtNamedDeclaration

internal class KaFirResolveExtensionInfoProvider(
    override val analysisSessionProvider: () -> KaFirSession
) : KaBaseSessionComponent<KaFirSession>(), KaInternalsResolveExtensionInfoProvider, KaFirSessionComponent {
    override fun resolveExtensionScopeWithTopLevelDeclarations(): KaScope = withValidityAssertion {
		log.debug(">>> Entering resolveExtensionScopeWithTopLevelDeclarations()")
        val tools = analysisSession.extensionTools
        if (tools.isEmpty()) return KaBaseEmptyScope(token)
        return KaFirResolveExtensionScope(analysisSession, tools)
    }

    override fun isResolveExtensionFile(virtualFile: VirtualFile): Boolean = withValidityAssertion {
		log.debug(">>> Entering isResolveExtensionFile(virtualFile={})", virtualFile)
        virtualFile.navigationTargetsProvider != null
		log.debug("<<< Exiting isResolveExtensionFile(virtualFile={})", virtualFile)
    }

    override fun isFromResolveExtension(element: KtElement): Boolean = withValidityAssertion {
		log.debug(">>> Entering isFromResolveExtension(element={})", element)
        element.containingKtFile.virtualFile?.let { isResolveExtensionFile(it) } == true
		log.debug("<<< Exiting isFromResolveExtension(element={})", element)
    }

    override fun resolveExtensionNavigationElements(element: KtElement): Collection<PsiElement> = withValidityAssertion {
		log.debug(">>> Entering resolveExtensionNavigationElements(element={})", element)
        val targetsProvider = element.containingFile?.virtualFile?.navigationTargetsProvider ?: return emptyList()
		log.debug("<<< Exiting resolveExtensionNavigationElements(element={})", element)
        return with(targetsProvider) { analysisSession.getNavigationTargets(element) }
    }
}

private class KaFirResolveExtensionScope(
    private val analysisSession: KaFirSession,
    private val tools: List<LLFirResolveExtensionTool>,
) : KaBaseScope() {
    init {
        require(tools.isNotEmpty())
		import org.slf4j.LoggerFactory
    }

    override val token: KaLifetimeToken get() = analysisSession.token

    override fun callables(nameFilter: (Name) -> Boolean): Sequence<KaCallableSymbol> = withValidityAssertion {
		private val log = LoggerFactory.getLogger(KaFirResolveExtensionInfoProvider::class.java)
        getTopLevelDeclarations(nameFilter) { it.getTopLevelCallables() }
		log.debug(">>> Entering callables(nameFilter={})", nameFilter)
		log.debug("<<< Exiting callables(nameFilter={})", nameFilter)
    }

    override fun callables(names: Collection<Name>): Sequence<KaCallableSymbol> = withValidityAssertion {
        if (names.isEmpty()) return emptySequence()
        val namesSet = names.toSet()
        return callables { it in namesSet }
    }

    override fun classifiers(nameFilter: (Name) -> Boolean): Sequence<KaClassifierSymbol> = withValidityAssertion {
		log.debug(">>> Entering classifiers(nameFilter={})", nameFilter)
        getTopLevelDeclarations(nameFilter) { it.getTopLevelClassifiers() }
		log.debug("<<< Exiting classifiers(nameFilter={})", nameFilter)
    }

    override fun classifiers(names: Collection<Name>): Sequence<KaClassifierSymbol> = withValidityAssertion {
        if (names.isEmpty()) return emptySequence()
        val namesSet = names.toSet()
        return classifiers { it in namesSet }
    }

    private inline fun <D : KtNamedDeclaration, reified S : KaDeclarationSymbol> getTopLevelDeclarations(
        crossinline nameFilter: (Name) -> Boolean,
		log.debug(">>> Entering getTopLevelDeclarations(nameFilter={},getDeclarationsByProvider={})", nameFilter, getDeclarationsByProvider)
		log.debug("<<< Exiting getTopLevelDeclarations(nameFilter={},getDeclarationsByProvider={})", nameFilter, getDeclarationsByProvider)
        crossinline getDeclarationsByProvider: (LLFirResolveExtensionToolDeclarationProvider) -> Sequence<D>,
    ): Sequence<S> = sequence {
        for (tool in tools) {
            for (declaration in getDeclarationsByProvider(tool.declarationProvider)) {
                val declarationName = declaration.nameAsName ?: continue
                if (!nameFilter(declarationName)) continue
                with(analysisSession) {
                    yield(declaration.symbol as S)
                }
            }
        }
    }

    override val constructors: Sequence<KaConstructorSymbol>
        get() = withValidityAssertion { emptySequence() }

    override fun getPackageSymbols(nameFilter: (Name) -> Boolean): Sequence<KaPackageSymbol> = withValidityAssertion {
		log.debug(">>> Entering getPackageSymbols(nameFilter={})", nameFilter)
        sequence {
            // Only emit package symbols for top-level packages (subpackages of root). This matches the behavior
            // of the root-level KtFirPackageScope.
            val seenTopLevelPackages = mutableSetOf<Name>()
            for (tool in tools) {
                for (packageName in tool.packageFilter.getAllSubPackages(FqName.ROOT)) {
                    if (seenTopLevelPackages.add(packageName) && nameFilter(packageName)) {
                        yield(analysisSession.firSymbolBuilder.createPackageSymbol(FqName.ROOT.child(packageName)))
                    }
                }
            }
        }
		log.debug("<<< Exiting getPackageSymbols(nameFilter={})", nameFilter)
    }

    override fun getPossibleCallableNames(): Set<Name> = withValidityAssertion {
		log.debug(">>> Entering getPossibleCallableNames()")
        tools.flatMapTo(mutableSetOf()) { it.declarationProvider.getTopLevelCallableNames() }
		log.debug("<<< Exiting getPossibleCallableNames()")
    }

    override fun getPossibleClassifierNames(): Set<Name> = withValidityAssertion {
		log.debug(">>> Entering getPossibleClassifierNames()")
        tools.flatMapTo(mutableSetOf()) { it.declarationProvider.getTopLevelClassifierNames() }
		log.debug("<<< Exiting getPossibleClassifierNames()")
    }
}
