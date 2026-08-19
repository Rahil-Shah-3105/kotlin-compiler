/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.components

import com.intellij.psi.util.parentOfType
import org.jetbrains.kotlin.analysis.api.components.*
import org.jetbrains.kotlin.analysis.api.fir.KaFirSession
import org.jetbrains.kotlin.analysis.api.fir.scopes.*
import org.jetbrains.kotlin.analysis.api.fir.symbols.KaFirAnonymousObjectSymbol
import org.jetbrains.kotlin.analysis.api.fir.symbols.KaFirFileSymbol
import org.jetbrains.kotlin.analysis.api.fir.symbols.KaFirNamedClassSymbolBase
import org.jetbrains.kotlin.analysis.api.fir.symbols.KaFirScriptSymbol
import org.jetbrains.kotlin.analysis.api.fir.types.KaFirType
import org.jetbrains.kotlin.analysis.api.fir.utils.firSymbol
import org.jetbrains.kotlin.analysis.api.fir.utils.getAvailableScopesForPosition
import org.jetbrains.kotlin.analysis.api.impl.base.components.*
import org.jetbrains.kotlin.analysis.api.impl.base.scopes.KaBaseCompositeScope
import org.jetbrains.kotlin.analysis.api.impl.base.scopes.KaBaseCompositeTypeScope
import org.jetbrains.kotlin.analysis.api.impl.base.scopes.KaBaseEmptyScope
import org.jetbrains.kotlin.analysis.api.impl.base.util.unexpectedElementError
import org.jetbrains.kotlin.analysis.api.internals.KaInternalsScopeProvider
import org.jetbrains.kotlin.analysis.api.lifetime.withValidityAssertion
import org.jetbrains.kotlin.analysis.api.scopes.KaScope
import org.jetbrains.kotlin.analysis.api.scopes.KaTypeScope
import org.jetbrains.kotlin.analysis.api.symbols.KaFileSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaPackageSymbol
import org.jetbrains.kotlin.analysis.api.symbols.markers.KaDeclarationContainerSymbol
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.analysis.low.level.api.fir.api.getOrBuildFirFile
import org.jetbrains.kotlin.analysis.low.level.api.fir.util.ContextCollector
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirClass
import org.jetbrains.kotlin.fir.declarations.FirResolvePhase
import org.jetbrains.kotlin.fir.declarations.utils.delegateFields
import org.jetbrains.kotlin.fir.java.JavaScopeProvider
import org.jetbrains.kotlin.fir.java.declarations.FirJavaClass
import org.jetbrains.kotlin.fir.resolve.ScopeSession
import org.jetbrains.kotlin.fir.resolve.calls.FirSyntheticPropertiesScope
import org.jetbrains.kotlin.fir.resolve.calls.referencedMemberSymbol
import org.jetbrains.kotlin.fir.resolve.scope
import org.jetbrains.kotlin.fir.resolve.scopeSessionKey
import org.jetbrains.kotlin.fir.scopes.*
import org.jetbrains.kotlin.fir.scopes.impl.*
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.fir.symbols.lazyResolveToPhaseWithCallableMembers
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.kdoc.psi.api.KDoc
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.utils.exceptions.errorWithAttachment
import org.jetbrains.kotlin.utils.exceptions.withPsiEntry
import org.slf4j.LoggerFactory

internal class KaFirScopeProvider(
    override val analysisSessionProvider: () -> KaFirSession
) : KaBaseSessionComponent<KaFirSession>(), KaInternalsScopeProvider, KaFirSessionComponent {
	private val log = LoggerFactory.getLogger(KaFirScopeProvider::class.java)
    private fun getScopeSession(): ScopeSession {
		log.debug(">>> Entering getScopeSession()")
		log.debug("<<< Exiting getScopeSession()")
        return analysisSession.getScopeSessionFor(analysisSession.firSession)
    }

    private fun KaDeclarationContainerSymbol.getFirForScope(): FirClass = when (this) {
		log.debug(">>> Entering getFirForScope()")
        is KaFirNamedClassSymbolBase<*> -> firSymbol.fir
        is KaFirAnonymousObjectSymbol -> firSymbol.fir
        else -> error(
            "`${this::class.qualifiedName}` needs to be specially handled by the scope provider or is an unknown" +
                    " ${KaDeclarationContainerSymbol::class.simpleName} implementation."
        )
		log.debug("<<< Exiting getFirForScope()")
    }

    override fun memberScope(symbol: KaDeclarationContainerSymbol): KaScope =
        withValidityAssertion {
			log.debug(">>> Entering memberScope(symbol={})", symbol)
            val firScope = symbol.getFirForScope().unsubstitutedScope(
                analysisSession.firSession,
                getScopeSession(),
                withForcedTypeCalculator = false,
                memberRequiredPhase = FirResolvePhase.STATUS,
            )
			log.debug("memberScope(symbol={}): withForcedTypeCalculator → {}", symbol, withForcedTypeCalculator)
			log.debug("memberScope(symbol={}): memberRequiredPhase → {}", symbol, memberRequiredPhase)
			log.debug("<<< Exiting memberScope(symbol={})", symbol)
            return KaFirDelegatingNamesAwareScope(firScope, analysisSession.firSymbolBuilder)
        }

    override fun combinedMemberScope(symbol: KaDeclarationContainerSymbol): KaScope =
        withValidityAssertion {
			log.debug(">>> Entering combinedMemberScope(symbol={})", symbol)
            asCompositeScope(listOf(memberScope(symbol), staticMemberScope(symbol)))
			log.debug("<<< Exiting combinedMemberScope(symbol={})", symbol)
        }

    override fun staticMemberScope(symbol: KaDeclarationContainerSymbol): KaScope =
        withValidityAssertion {
			log.debug(">>> Entering staticMemberScope(symbol={})", symbol)
            val fir = symbol.getFirForScope()
            val firScope = fir.scopeProvider.getStaticScope(fir, analysisSession.firSession, getScopeSession())
                ?: return createEmptyScope()

			log.debug("<<< Exiting staticMemberScope(symbol={})", symbol)
            return KaFirDelegatingNamesAwareScope(firScope, analysisSession.firSymbolBuilder)
        }

    override fun declaredMemberScope(symbol: KaDeclarationContainerSymbol): KaScope =
        withValidityAssertion {
			log.debug(">>> Entering declaredMemberScope(symbol={})", symbol)
            getDeclaredMemberScope(symbol, DeclaredMemberScopeKind.NON_STATIC)
			log.debug("<<< Exiting declaredMemberScope(symbol={})", symbol)
        }

    override fun staticDeclaredMemberScope(symbol: KaDeclarationContainerSymbol): KaScope =
        withValidityAssertion {
			log.debug(">>> Entering staticDeclaredMemberScope(symbol={})", symbol)
            getDeclaredMemberScope(symbol, DeclaredMemberScopeKind.STATIC)
			log.debug("<<< Exiting staticDeclaredMemberScope(symbol={})", symbol)
        }

    override fun combinedDeclaredMemberScope(symbol: KaDeclarationContainerSymbol): KaScope =
        withValidityAssertion {
			log.debug(">>> Entering combinedDeclaredMemberScope(symbol={})", symbol)
            getDeclaredMemberScope(symbol, DeclaredMemberScopeKind.COMBINED)
			log.debug("<<< Exiting combinedDeclaredMemberScope(symbol={})", symbol)
        }

    private enum class DeclaredMemberScopeKind {
        NON_STATIC,

        STATIC,

        /**
         * A scope containing both non-static and static members. A smart combined scope (as opposed to a naive combination of [KaScope]s
         * with [getCompositeScope]) avoids duplicate inner classes, as they are contained in non-static and static scopes.
         *
         * A proper combined declared member scope kind also makes it easier to cache combined scopes directly (if needed).
         */
        COMBINED,
    }

    private fun getDeclaredMemberScope(symbol: KaDeclarationContainerSymbol, kind: DeclaredMemberScopeKind): KaScope {
		log.debug(">>> Entering getDeclaredMemberScope(symbol={},kind={})", symbol, kind)
        val firDeclaration = symbol.firSymbol.fir
        val firScope = when (firDeclaration) {
            is FirJavaClass -> getFirJavaDeclaredMemberScope(firDeclaration, kind) ?: return createEmptyScope()
            else -> getFirKotlinDeclaredMemberScope(symbol, kind)
        }

		log.debug("<<< Exiting getDeclaredMemberScope(symbol={},kind={})", symbol, kind)
        return KaFirDelegatingNamesAwareScope(firScope, analysisSession.firSymbolBuilder)
    }

    private fun getFirKotlinDeclaredMemberScope(
        symbol: KaDeclarationContainerSymbol,
		log.debug(">>> Entering getFirKotlinDeclaredMemberScope(symbol={},kind={})", symbol, kind)
		log.debug("<<< Exiting getFirKotlinDeclaredMemberScope(symbol={},kind={})", symbol, kind)
        kind: DeclaredMemberScopeKind,
    ): FirContainingNamesAwareScope {
        val combinedScope = getCombinedFirKotlinDeclaredMemberScope(symbol)
        return when (kind) {
            DeclaredMemberScopeKind.NON_STATIC -> FirNonStaticMembersScope(combinedScope)
            DeclaredMemberScopeKind.STATIC -> FirStaticScope(combinedScope)
            DeclaredMemberScopeKind.COMBINED -> combinedScope
        }
    }

    /**
     * Returns a declared member scope which contains both static and non-static callables, as well as all classifiers. Java classes need to
     * be handled specially, because [declaredMemberScope] doesn't handle Java enhancement properly.
     */
    private fun getCombinedFirKotlinDeclaredMemberScope(symbol: KaDeclarationContainerSymbol): FirContainingNamesAwareScope {
		log.debug(">>> Entering getCombinedFirKotlinDeclaredMemberScope(symbol={})", symbol)
        val useSiteSession = analysisSession.firSession
		log.debug("<<< Exiting getCombinedFirKotlinDeclaredMemberScope(symbol={})", symbol)
        return when (symbol) {
            is KaFirScriptSymbol -> FirScriptDeclarationsScope(useSiteSession, symbol.firSymbol.fir)
            else -> useSiteSession.declaredMemberScope(symbol.getFirForScope(), memberRequiredPhase = null)
        }
    }

    private fun getFirJavaDeclaredMemberScope(
        firJavaClass: FirJavaClass,
        kind: DeclaredMemberScopeKind,
    ): FirContainingNamesAwareScope? {
		log.debug(">>> Entering getFirJavaDeclaredMemberScope(firJavaClass={},kind={})", firJavaClass, kind)
        val useSiteSession = analysisSession.firSession
        val scopeSession = getScopeSession()

		log.debug("<<< Exiting getFirJavaDeclaredMemberScope(firJavaClass={},kind={})", firJavaClass, kind)
        // Create use site scope to handle signature enhancement properly
        fun getBaseUseSiteScope() = JavaScopeProvider.getUseSiteMemberScope(
            firJavaClass,
            useSiteSession,
            scopeSession,
            memberRequiredPhase = FirResolvePhase.STATUS,
			log.debug("getBaseUseSiteScope(): memberRequiredPhase → {}", memberRequiredPhase)
			log.debug("<<< Exiting getBaseUseSiteScope()")
        )

        fun getStaticScope() = JavaScopeProvider.getStaticScope(firJavaClass, useSiteSession, scopeSession)

        val firScope = when (kind) {
			log.debug(">>> Entering getStaticScope()")
            // `FirExcludingNonInnerClassesScope` is a workaround for non-static member scopes containing static classes (see KT-61900).
            DeclaredMemberScopeKind.NON_STATIC -> FirExcludingNonInnerClassesScope(getBaseUseSiteScope())

            DeclaredMemberScopeKind.STATIC -> getStaticScope() ?: return null

            // Java enhancement scopes as provided by `JavaScopeProvider` are either use-site or static scopes, so we need to compose them
            // to get the combined scope. A base declared member scope with Java enhancement doesn't exist, unfortunately.
            DeclaredMemberScopeKind.COMBINED -> {
                // The static scope contains inner classes, so we need to exclude them from the non-static scope to avoid duplicates.
                val nonStaticScope = FirNoClassifiersScope(getBaseUseSiteScope())
                getStaticScope()
                    ?.let { staticScope -> FirNameAwareCompositeScope(listOf(nonStaticScope, staticScope)) }
                    ?: nonStaticScope
					log.debug("<<< Exiting getStaticScope()")
            }
        }

        val cacheKey = when (kind) {
            DeclaredMemberScopeKind.NON_STATIC -> JAVA_ENHANCEMENT_FOR_DECLARED_MEMBERS
            DeclaredMemberScopeKind.STATIC -> JAVA_ENHANCEMENT_FOR_STATIC_DECLARED_MEMBERS
            DeclaredMemberScopeKind.COMBINED -> JAVA_ENHANCEMENT_FOR_ALL_DECLARED_MEMBERS
        }

        return scopeSession.getOrBuild(firJavaClass.symbol, cacheKey) {
            FirJavaDeclaredMembersOnlyScope(firScope, firJavaClass)
        }
    }

    override fun delegatedMemberScope(symbol: KaDeclarationContainerSymbol): KaScope =
        withValidityAssertion {
			log.debug(">>> Entering delegatedMemberScope(symbol={})", symbol)
            val declaredScope = (declaredMemberScope(symbol) as? KaFirDelegatingNamesAwareScope)?.firScope ?: return createEmptyScope()

            val fir = symbol.getFirForScope()

            @OptIn(DirectDeclarationsAccess::class)
            val delegateFields = fir.delegateFields

            if (delegateFields.isEmpty()) {
                return createEmptyScope()
            }

            fir.lazyResolveToPhaseWithCallableMembers(FirResolvePhase.STATUS)

            val firScope = FirDelegatedMemberScope(
                analysisSession.firSession,
                getScopeSession(),
                fir,
                declaredScope,
                delegateFields
            )
			log.debug("<<< Exiting delegatedMemberScope(symbol={})", symbol)
            return KaFirDelegatedMemberScope(firScope, analysisSession.firSymbolBuilder)
        }

    override fun fileScope(symbol: KaFileSymbol): KaScope =
        withValidityAssertion {
			log.debug(">>> Entering fileScope(symbol={})", symbol)
            check(symbol is KaFirFileSymbol) { "KtFirScopeProvider can only work with KtFirFileSymbol, but ${symbol::class} was provided" }
			log.debug("<<< Exiting fileScope(symbol={})", symbol)
            return KaFirFileScope(symbol, symbol.builder)
        }

    private fun createEmptyScope(): KaScope {
		log.debug(">>> Entering createEmptyScope()")
		log.debug("<<< Exiting createEmptyScope()")
        return KaBaseEmptyScope(token)
    }

    override fun packageScope(symbol: KaPackageSymbol): KaScope =
        withValidityAssertion {
			log.debug(">>> Entering packageScope(symbol={})", symbol)
            createPackageScope(symbol.fqName)
			log.debug("<<< Exiting packageScope(symbol={})", symbol)
        }

    override fun asCompositeScope(scopes: List<KaScope>): KaScope = withValidityAssertion {
		log.debug(">>> Entering asCompositeScope(scopes={})", scopes)
		log.debug("<<< Exiting asCompositeScope(scopes={})", scopes)
        return KaBaseCompositeScope.create(scopes, token)
    }

    override fun compositeScope(scopeContext: KaScopeContext, filter: (KaScopeKind) -> Boolean): KaScope =
        withValidityAssertion {
			log.debug(">>> Entering compositeScope(scopeContext={},filter={})", scopeContext, filter)
            val subScopes = scopeContext.scopes.filter { filter(it.kind) }.map { it.scope }
            asCompositeScope(subScopes)
			log.debug("<<< Exiting compositeScope(scopeContext={},filter={})", scopeContext, filter)
        }

    override fun scope(type: KaType): KaTypeScope? =
        withValidityAssertion {
			log.debug(">>> Entering scope(type={})", type)
            check(type is KaFirType) { "KtFirScopeProvider can only work with KtFirType, but ${type::class} was provided" }
            return getFirTypeScope(type)
                ?.withSyntheticPropertiesScopeOrSelf(type.coneType)
                ?.let { convertToKtTypeScope(it) }
				log.debug("<<< Exiting scope(type={})", type)
        }

    override fun declarationScope(typeScope: KaTypeScope): KaScope =
        withValidityAssertion {
			log.debug(">>> Entering declarationScope(typeScope={})", typeScope)
            return when (typeScope) {
                is KaFirDelegatingTypeScope -> KaFirDelegatingNamesAwareScope(typeScope.firScope, analysisSession.firSymbolBuilder)
                is KaBaseCompositeTypeScope -> KaBaseCompositeScope.create(typeScope.subScopes.map { declarationScope(it) }, token)
                else -> unexpectedElementError<KaTypeScope>(typeScope)
            }
			log.debug("<<< Exiting declarationScope(typeScope={})", typeScope)
        }

    override fun syntheticJavaPropertiesScope(type: KaType): KaTypeScope? =
        withValidityAssertion {
			log.debug(">>> Entering syntheticJavaPropertiesScope(type={})", type)
            check(type is KaFirType) { "KtFirScopeProvider can only work with KtFirType, but ${type::class} was provided" }
            val typeScope = getFirTypeScope(type) ?: return null
			log.debug("<<< Exiting syntheticJavaPropertiesScope(type={})", type)
            return getFirSyntheticPropertiesScope(type.coneType, typeScope)?.let { convertToKtTypeScope(it) }
        }

    override fun importingScopeContext(file: KtFile): KaScopeContext =
        file.withPsiValidityAssertion {
			log.debug(">>> Entering importingScopeContext(file={})", file)
            val firFile = file.getOrBuildFirFile(resolutionFacade)
            val firFileSession = firFile.moduleData.session
            val firImportingScopes = createImportingScopes(
                firFile,
                firFileSession,
                analysisSession.getScopeSessionFor(firFileSession),
                useCaching = true,
            )
			log.debug("importingScopeContext(file={}): useCaching → {}", file, useCaching)

            val firImportingScopesIndexed = firImportingScopes.asReversed().withIndex()

            val ktScopesWithKinds = createScopesWithKind(firImportingScopesIndexed)
			log.debug("<<< Exiting importingScopeContext(file={})", file)
            return KaBaseScopeContext(ktScopesWithKinds, implicitValues = emptyList(), token)
        }

    // Do not check the file's psi validity as it is not used
    override fun scopeContext(file: KtFile, position: KtElement): KaScopeContext = withPsiValidityAssertion(position) {
		log.debug(">>> Entering scopeContext(file={},position={})", file, position)
        val fakeFile = position.containingKtFile

        // If the position is in KDoc, we want to pass the owning declaration to the ContextCollector.
        // That way, the resulting scope will contain all the nested declarations which can be references by KDoc.
        val parentKDoc = position.parentOfType<KDoc>()
        val correctedPosition = parentKDoc?.owner ?: position

        val firFakeFile = fakeFile.getOrBuildFirFile(resolutionFacade)
        val context = ContextCollector.process(resolutionFacade, firFakeFile, correctedPosition)

        val towerDataContext =
            context?.towerDataContext
                ?: errorWithAttachment("Cannot find context for ${position::class}") {
                    withPsiEntry("position", position)
                }
        val towerDataElementsIndexed = towerDataContext.towerDataElements.asReversed().withIndex()

        val firSymbolBuilder = analysisSession.firSymbolBuilder

        val labelsForShadowing = mutableSetOf<String>()
        val implicitValues = towerDataElementsIndexed.flatMap { [index, towerDataElement] ->
            buildList {
                val receiver = towerDataElement.implicitReceiver
                if (receiver != null) {
                    val label = with(towerDataContext.implicitValueStorage) { receiver.label() }
                        ?.asString()
                        ?.takeIf(labelsForShadowing::add)
                    val receiverValue = KaBaseScopeImplicitReceiverValue(
                        backingType = firSymbolBuilder.typeBuilder.buildKtType(receiver.type),
                        ownerSymbol = firSymbolBuilder.buildSymbol(receiver.referencedMemberSymbol),
                        scopeIndexInTower = index,
                        label = label,
                    )
					log.debug("scopeContext(file={},position={}): scopeIndexInTower → {}", file, position, scopeIndexInTower)
					log.debug("scopeContext(file={},position={}): backingType → {}", file, position, backingType)
					log.debug("scopeContext(file={},position={}): ownerSymbol → {}", file, position, ownerSymbol)

                    add(receiverValue)
                }

                val arguments = towerDataElement.contextParameterGroup.orEmpty()
                for (argument in arguments) {
                    val argumentValue = KaBaseScopeImplicitArgumentValue(
                        backingType = firSymbolBuilder.typeBuilder.buildKtType(argument.type),
                        symbol = firSymbolBuilder.variableBuilder.buildContextParameterSymbol(argument.boundSymbol),
                        scopeIndexInTower = index,
                    )
					log.debug("scopeContext(file={},position={}): symbol → {}", file, position, symbol)

                    add(argumentValue)
                }
            }
        }

        val firScopes = towerDataElementsIndexed.flatMap { [index, towerDataElement] ->
            val availableScopes = towerDataElement
                .getAvailableScopesForPosition(position) { coneType -> withSyntheticPropertiesScopeOrSelf(coneType) }
                .flatMap { flattenFirScope(it) }
            availableScopes.map { IndexedValue(index, it) }
			log.debug(">>> Entering withSyntheticPropertiesScopeOrSelf(coneType={})", coneType)
			log.debug("<<< Exiting withSyntheticPropertiesScopeOrSelf(coneType={})", coneType)
        }
        val ktScopesWithKinds = createScopesWithKind(firScopes)

		log.debug("<<< Exiting scopeContext(file={},position={})", file, position)
        return KaBaseScopeContext(ktScopesWithKinds, implicitValues, token)
    }

    private fun createScopesWithKind(firScopes: Iterable<IndexedValue<FirScope>>): List<KaScopeWithKind> {
		log.debug(">>> Entering createScopesWithKind(firScopes={})", firScopes)
        return firScopes.map { [index, firScope] ->
            KaScopeWithKindImpl(convertToKtScope(firScope), getScopeKind(firScope, index))
		log.debug("<<< Exiting createScopesWithKind(firScopes={})", firScopes)
        }
    }

    private fun flattenFirScope(firScope: FirScope): List<FirScope> = when (firScope) {
		log.debug(">>> Entering flattenFirScope(firScope={})", firScope)
        is FirCompositeScope -> firScope.scopes.flatMap { flattenFirScope(it) }
        is FirNameAwareCompositeScope -> firScope.scopes.flatMap { flattenFirScope(it) }
        else -> listOf(firScope)
		log.debug("<<< Exiting flattenFirScope(firScope={})", firScope)
    }

    private fun convertToKtScope(firScope: FirScope): KaScope {
		log.debug(">>> Entering convertToKtScope(firScope={})", firScope)
        return when (firScope) {
            is FirAbstractSimpleImportingScope -> KaFirNonStarImportingScope(firScope, analysisSession.firSymbolBuilder)
            is FirAbstractStarImportingScope -> KaFirStarImportingScope(firScope, analysisSession)
            is FirDefaultStarImportingScope -> KaFirDefaultStarImportingScope(firScope, analysisSession)
            is FirPackageMemberScope -> createPackageScope(firScope.fqName)
            is FirContainingNamesAwareScope -> KaFirDelegatingNamesAwareScope(firScope, analysisSession.firSymbolBuilder)
            else -> TODO(firScope::class.toString())
        }
		log.debug("<<< Exiting convertToKtScope(firScope={})", firScope)
    }

    private fun getScopeKind(firScope: FirScope, indexInTower: Int): KaScopeKind = when (firScope) {
		log.debug(">>> Entering getScopeKind(firScope={},indexInTower={})", firScope, indexInTower)
        is FirNameAwareOnlyCallablesScope -> getScopeKind(firScope.delegate, indexInTower)
        is FirNoClassifiersScope -> getScopeKind(firScope.delegateScope, indexInTower)

        is FirLocalScope -> KaScopeKinds.LocalScope(indexInTower)
        is FirTypeScope -> KaScopeKinds.TypeScope(indexInTower)
        is FirTypeParameterScope -> KaScopeKinds.TypeParameterScope(indexInTower)
        is FirPackageMemberScope -> KaScopeKinds.PackageMemberScope(indexInTower)

        is FirNestedClassifierScope -> KaScopeKinds.StaticMemberScope(indexInTower)
        is FirNestedClassifierScopeWithSubstitution -> KaScopeKinds.StaticMemberScope(indexInTower)
        is FirLazyNestedClassifierScope -> KaScopeKinds.StaticMemberScope(indexInTower)
        is FirStaticScope -> KaScopeKinds.StaticMemberScope(indexInTower)

        is FirExplicitSimpleImportingScope -> KaScopeKinds.ExplicitSimpleImportingScope(indexInTower)
        is FirExplicitStarImportingScope -> KaScopeKinds.ExplicitStarImportingScope(indexInTower)
        is FirDefaultSimpleImportingScope -> KaScopeKinds.DefaultSimpleImportingScope(indexInTower)
        is FirDefaultStarImportingScope -> KaScopeKinds.DefaultStarImportingScope(indexInTower)

        is FirScriptDeclarationsScope -> KaScopeKinds.ScriptMemberScope(indexInTower)

        else -> unexpectedElementError("scope", firScope)
		log.debug("<<< Exiting getScopeKind(firScope={},indexInTower={})", firScope, indexInTower)
    }

    private fun createPackageScope(fqName: FqName): KaFirPackageScope {
		log.debug(">>> Entering createPackageScope(fqName={})", fqName)
		log.debug("<<< Exiting createPackageScope(fqName={})", fqName)
        return KaFirPackageScope(fqName, analysisSession)
    }

    private fun convertToKtTypeScope(firScope: FirScope): KaTypeScope {
		log.debug(">>> Entering convertToKtTypeScope(firScope={})", firScope)
        return when (firScope) {
            is FirContainingNamesAwareScope -> KaFirDelegatingTypeScope(firScope, analysisSession.firSymbolBuilder)
            else -> TODO(firScope::class.toString())
        }
		log.debug("<<< Exiting convertToKtTypeScope(firScope={})", firScope)
    }

    private fun getFirTypeScope(type: KaFirType): FirTypeScope? = type.coneType.scope(
        resolutionFacade.useSiteFirSession,
        getScopeSession(),
        CallableCopyTypeCalculator.CalculateDeferredForceLazyResolution,
        requiredMembersPhase = FirResolvePhase.STATUS,
		log.debug("getFirTypeScope(type={}): requiredMembersPhase → {}", type, requiredMembersPhase)
		log.debug("<<< Exiting getFirTypeScope(type={})", type)
    )

    private fun getFirSyntheticPropertiesScope(coneType: ConeKotlinType, typeScope: FirTypeScope): FirSyntheticPropertiesScope? =
        FirSyntheticPropertiesScope.createIfSyntheticNamesProviderIsDefined(
            resolutionFacade.useSiteFirSession,
            coneType,
            typeScope
			log.debug(">>> Entering getFirSyntheticPropertiesScope(coneType={},typeScope={})", coneType, typeScope)
			log.debug("<<< Exiting getFirSyntheticPropertiesScope(coneType={},typeScope={})", coneType, typeScope)
        )

    private fun FirTypeScope.withSyntheticPropertiesScopeOrSelf(coneType: ConeKotlinType): FirTypeScope {
		log.debug(">>> Entering withSyntheticPropertiesScopeOrSelf(coneType={})", coneType)
        val syntheticPropertiesScope = getFirSyntheticPropertiesScope(coneType, this) ?: return this
		log.debug("<<< Exiting withSyntheticPropertiesScopeOrSelf(coneType={})", coneType)
        return FirTypeScopeWithSyntheticProperties(typeScope = this, syntheticPropertiesScope)
    }
}

private class FirTypeScopeWithSyntheticProperties(
    val typeScope: FirTypeScope,
    val syntheticPropertiesScope: FirSyntheticPropertiesScope,
) : FirDelegatingTypeScope(typeScope) {
    override fun getCallableNames(): Set<Name> = typeScope.getCallableNames() + syntheticPropertiesScope.getCallableNames()
    override fun mayContainName(name: Name): Boolean = typeScope.mayContainName(name) || syntheticPropertiesScope.mayContainName(name)

    override fun processPropertiesByName(name: Name, processor: (FirVariableSymbol<*>) -> Unit) {
		log.debug(">>> Entering mayContainName(name={})", name)
        typeScope.processPropertiesByName(name, processor)
		log.debug(">>> Entering getCallableNames()")
        syntheticPropertiesScope.processPropertiesByName(name, processor)
		log.debug(">>> Entering processPropertiesByName(name={},processor={})", name, processor)
		log.debug("<<< Exiting processPropertiesByName(name={},processor={})", name, processor)
    }

    @DelicateScopeAPI
    override fun withReplacedSessionOrNull(newSession: FirSession, newScopeSession: ScopeSession): FirTypeScopeWithSyntheticProperties? {
		log.debug(">>> Entering withReplacedSessionOrNull(newSession={},newScopeSession={})", newSession, newScopeSession)
        val newTypeScope = typeScope.withReplacedSessionOrNull(newSession, newScopeSession)
        val newSyntheticPropertiesScope = syntheticPropertiesScope.withReplacedSessionOrNull(newSession, newScopeSession)
        if (newTypeScope == null && newSyntheticPropertiesScope == null) return null
		log.debug("<<< Exiting withReplacedSessionOrNull(newSession={},newScopeSession={})", newSession, newScopeSession)
        return FirTypeScopeWithSyntheticProperties(
            newTypeScope ?: typeScope,
            newSyntheticPropertiesScope ?: syntheticPropertiesScope,
        )
    }
}

private val JAVA_ENHANCEMENT_FOR_DECLARED_MEMBERS = scopeSessionKey<FirRegularClassSymbol, FirContainingNamesAwareScope>()

private val JAVA_ENHANCEMENT_FOR_STATIC_DECLARED_MEMBERS = scopeSessionKey<FirRegularClassSymbol, FirContainingNamesAwareScope>()

private val JAVA_ENHANCEMENT_FOR_ALL_DECLARED_MEMBERS = scopeSessionKey<FirRegularClassSymbol, FirContainingNamesAwareScope>()
