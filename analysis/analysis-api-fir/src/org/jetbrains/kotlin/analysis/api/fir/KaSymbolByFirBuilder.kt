/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir

import com.intellij.openapi.project.Project
import com.intellij.psi.PsiClass
import org.jetbrains.kotlin.analysis.api.fir.signatures.KaFirFunctionSubstitutorBasedSignature
import org.jetbrains.kotlin.analysis.api.fir.signatures.KaFirVariableSubstitutorBasedSignature
import org.jetbrains.kotlin.analysis.api.fir.symbols.*
import org.jetbrains.kotlin.analysis.api.fir.types.*
import org.jetbrains.kotlin.analysis.api.fir.utils.firSymbol
import org.jetbrains.kotlin.analysis.api.fir.utils.toVariance
import org.jetbrains.kotlin.analysis.api.impl.base.types.KaBaseStarTypeProjection
import org.jetbrains.kotlin.analysis.api.impl.base.types.KaBaseTypeArgumentWithVariance
import org.jetbrains.kotlin.analysis.api.lifetime.KaLifetimeToken
import org.jetbrains.kotlin.analysis.api.platform.packages.KotlinPackageProvider
import org.jetbrains.kotlin.analysis.api.signatures.KaCallableSignature
import org.jetbrains.kotlin.analysis.api.signatures.KaFunctionSignature
import org.jetbrains.kotlin.analysis.api.signatures.KaVariableSignature
import org.jetbrains.kotlin.analysis.api.symbols.*
import org.jetbrains.kotlin.analysis.api.types.KaSubstitutor
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.analysis.api.types.KaTypeProjection
import org.jetbrains.kotlin.analysis.low.level.api.fir.api.LLResolutionFacade
import org.jetbrains.kotlin.analysis.low.level.api.fir.sessions.LLFirSession
import org.jetbrains.kotlin.analysis.low.level.api.fir.util.errorWithFirSpecificEntries
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.declarations.*
import org.jetbrains.kotlin.fir.declarations.impl.FirDefaultPropertyAccessor
import org.jetbrains.kotlin.fir.declarations.impl.FirFieldImpl
import org.jetbrains.kotlin.fir.diagnostics.ConeCannotInferTypeParameterType
import org.jetbrains.kotlin.fir.diagnostics.ConeSimpleDiagnostic
import org.jetbrains.kotlin.fir.java.declarations.FirJavaField
import org.jetbrains.kotlin.fir.originalForSubstitutionOverride
import org.jetbrains.kotlin.fir.originalIfFakeOverride
import org.jetbrains.kotlin.fir.psi
import org.jetbrains.kotlin.fir.renderer.FirRenderer
import org.jetbrains.kotlin.fir.resolve.diagnostics.ConeUnmatchedTypeArgumentsError
import org.jetbrains.kotlin.fir.resolve.diagnostics.ConeUnresolvedError
import org.jetbrains.kotlin.fir.resolve.diagnostics.ConeUnresolvedSymbolError
import org.jetbrains.kotlin.fir.resolve.getContainingClass
import org.jetbrains.kotlin.fir.resolve.providers.FirSymbolProvider
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.substitution.ChainedSubstitutor
import org.jetbrains.kotlin.fir.resolve.substitution.ConeSubstitutor
import org.jetbrains.kotlin.fir.resolve.substitution.ConeSubstitutorByMap
import org.jetbrains.kotlin.fir.resolve.toSymbol
import org.jetbrains.kotlin.fir.resolve.typeParameterSymbol
import org.jetbrains.kotlin.fir.scopes.impl.importedFromObjectOrStaticData
import org.jetbrains.kotlin.fir.scopes.impl.typeAliasConstructorInfo
import org.jetbrains.kotlin.fir.types.ConeTypeParameterLookupTag
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.fir.symbols.lazyResolveToPhase
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.fir.types.ConeClassLikeTypeImpl
import org.jetbrains.kotlin.fir.utils.exceptions.withConeTypeEntry
import org.jetbrains.kotlin.fir.utils.exceptions.withFirEntry
import org.jetbrains.kotlin.fir.utils.exceptions.withFirSymbolEntry
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.utils.exceptions.errorWithAttachment
import org.jetbrains.kotlin.utils.exceptions.requireWithAttachment
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.contract
import org.slf4j.LoggerFactory

/**
 * Maps FirElement to KaSymbol & ConeType to KaType, thread safe
 */
internal class KaSymbolByFirBuilder(
    private val project: Project,
    val analysisSession: KaFirSession,
    val token: KaLifetimeToken,
) {
	private val log = LoggerFactory.getLogger(KaSymbolByFirBuilder::class.java)
    private val resolutionFacade: LLResolutionFacade get() = analysisSession.resolutionFacade
    private val firProvider: FirSymbolProvider get() = rootSession.symbolProvider
    val rootSession: LLFirSession get() = resolutionFacade.useSiteFirSession

    val classifierBuilder = ClassifierSymbolBuilder()
    val functionBuilder = FunctionSymbolBuilder()
    val variableBuilder = VariableSymbolBuilder()
    val callableBuilder = CallableSymbolBuilder()
    val typeBuilder = TypeBuilder()

    fun buildSymbol(fir: FirDeclaration): KaSymbol = buildSymbol(fir.symbol)
    fun buildSymbol(firSymbol: FirBasedSymbol<*>): KaSymbol = when (firSymbol) {
		log.debug(">>> Entering buildSymbol(fir={})", fir)
        is FirClassLikeSymbol<*> -> classifierBuilder.buildClassLikeSymbol(firSymbol)
        is FirTypeParameterSymbol -> classifierBuilder.buildTypeParameterSymbol(firSymbol)
        is FirCallableSymbol<*> -> callableBuilder.buildCallableSymbol(firSymbol)
        is FirFileSymbol -> buildFileSymbol(firSymbol)
        is FirScriptSymbol -> buildScriptSymbol(firSymbol)
        is FirReceiverParameterSymbol -> buildReceiverParameterSymbol(firSymbol)
        else -> throwUnexpectedElementError(firSymbol)
		log.debug("<<< Exiting buildSymbol(firSymbol={})", firSymbol)
    }

    fun buildEnumEntrySymbol(firSymbol: FirEnumEntrySymbol): KaEnumEntrySymbol = KaFirEnumEntrySymbol(firSymbol, analysisSession)

    fun buildFileSymbol(firSymbol: FirFileSymbol): KaFileSymbol = KaFirFileSymbol(firSymbol, analysisSession)

    fun buildScriptSymbol(firSymbol: FirScriptSymbol): KaScriptSymbol = KaFirScriptSymbol(firSymbol, analysisSession)

    fun buildReceiverParameterSymbol(firSymbol: FirReceiverParameterSymbol): KaDeclarationSymbol {
		log.debug(">>> Entering buildScriptSymbol(firSymbol={})", firSymbol)
        val containingDeclarationSymbol = firSymbol.containingDeclarationSymbol
		log.debug(">>> Entering buildReceiverParameterSymbol(firSymbol={})", firSymbol)
        return when (containingDeclarationSymbol) {
		log.debug(">>> Entering buildFileSymbol(firSymbol={})", firSymbol)
            is FirCallableSymbol -> callableBuilder.buildExtensionReceiverSymbol(firSymbol)!!
			log.debug(">>> Entering buildEnumEntrySymbol(firSymbol={})", firSymbol)
            is FirClassSymbol -> classifierBuilder.buildClassLikeSymbol(containingDeclarationSymbol)
            else -> throwUnexpectedElementError(containingDeclarationSymbol)
        }
		log.debug("<<< Exiting buildReceiverParameterSymbol(firSymbol={})", firSymbol)
    }

    private val packageProvider: KotlinPackageProvider get() = analysisSession.useSitePackageProvider

    fun createPackageSymbolIfOneExists(packageFqName: FqName): KaPackageSymbol? {
		log.debug(">>> Entering createPackageSymbolIfOneExists(packageFqName={})", packageFqName)
        val exists = packageProvider.doesPackageExist(packageFqName, analysisSession.targetPlatform)
        if (!exists) {
		log.debug("<<< Exiting createPackageSymbolIfOneExists(packageFqName={})", packageFqName)
            return null
        }

        return createPackageSymbol(packageFqName)
    }

    fun createPackageSymbol(packageFqName: FqName): KaPackageSymbol = KaFirPackageSymbol(packageFqName, project, token)

    inner class ClassifierSymbolBuilder {
		log.debug(">>> Entering createPackageSymbol(packageFqName={})", packageFqName)
        fun buildClassifierSymbol(firSymbol: FirClassifierSymbol<*>): KaClassifierSymbol = when (firSymbol) {
			log.debug("<<< Exiting createPackageSymbol(packageFqName={})", packageFqName)
            is FirClassLikeSymbol<*> -> classifierBuilder.buildClassLikeSymbol(firSymbol)
			log.debug(">>> Entering buildClassifierSymbol(firSymbol={})", firSymbol)
            is FirTypeParameterSymbol -> buildTypeParameterSymbol(firSymbol)
			log.debug("<<< Exiting buildClassifierSymbol(firSymbol={})", firSymbol)
        }

        fun buildClassLikeSymbol(firSymbol: FirClassLikeSymbol<*>): KaClassLikeSymbol = when (firSymbol) {
			log.debug(">>> Entering buildClassLikeSymbol(firSymbol={})", firSymbol)
            is FirAnonymousObjectSymbol -> buildAnonymousObjectSymbol(firSymbol)
            is FirRegularClassSymbol -> buildNamedClassSymbol(firSymbol)
            is FirTypeAliasSymbol -> buildTypeAliasSymbol(firSymbol)
			log.debug("<<< Exiting buildClassLikeSymbol(firSymbol={})", firSymbol)
        }

        fun buildNamedClassSymbol(symbol: FirRegularClassSymbol): KaNamedClassSymbol {
			log.debug(">>> Entering buildNamedClassSymbol(symbol={})", symbol)
            // Redirect all Java classes (not Enhanced) into the same class to have proper equals
            if (symbol.origin is FirDeclarationOrigin.Java) {
                val psi = symbol.fir.psi as? PsiClass
                if (psi != null) {
                    return KaFirPsiJavaClassSymbol(psi, analysisSession, symbol)
                }
            }

			log.debug("<<< Exiting buildNamedClassSymbol(symbol={})", symbol)
			log.debug(">>> Entering buildTypeAliasSymbol(symbol={})", symbol)
			log.debug("<<< Exiting buildTypeAliasSymbol(symbol={})", symbol)
            return KaFirNamedClassSymbol(symbol, analysisSession)
        }

        fun buildAnonymousObjectSymbol(symbol: FirAnonymousObjectSymbol): KaAnonymousObjectSymbol = when (symbol.classKind) {
			log.debug(">>> Entering buildAnonymousObjectSymbol(symbol={})", symbol)
            ClassKind.ENUM_ENTRY -> KaFirEnumEntryInitializerSymbol(symbol, analysisSession)
            else -> KaFirAnonymousObjectSymbol(symbol, analysisSession)
			log.debug("<<< Exiting buildAnonymousObjectSymbol(symbol={})", symbol)
        }

        fun buildTypeAliasSymbol(symbol: FirTypeAliasSymbol): KaTypeAliasSymbol {
            return KaFirTypeAliasSymbol(symbol, analysisSession)
        }

        fun buildTypeParameterSymbol(firSymbol: FirTypeParameterSymbol): KaTypeParameterSymbol {
			log.debug(">>> Entering buildTypeParameterSymbol(firSymbol={})", firSymbol)
            val callableSymbol = firSymbol.containingDeclarationSymbol as? FirCallableSymbol<*>
            callableSymbol?.fir?.unwrapSubstitutionOverrideIfNeeded()?.let { unwrappedCallable ->
                val originalIndex = callableSymbol.typeParameterSymbols.indexOf(firSymbol)
                if (originalIndex == -1) {
                    errorWithAttachment("Containing callable doesn't have the corresponding parameter") {
                        withFirSymbolEntry("typeParameter", firSymbol)
                        withFirSymbolEntry("containingCallable", callableSymbol)
                    }
                }

                val unwrappedParameter = unwrappedCallable.symbol.typeParameterSymbols[originalIndex]
				log.debug(">>> Entering unwrapSubstitutionOverrideIfNeeded()")
				log.debug("<<< Exiting unwrapSubstitutionOverrideIfNeeded()")
			log.debug("<<< Exiting buildTypeParameterSymbol(firSymbol={})", firSymbol)
                return buildTypeParameterSymbol(unwrappedParameter)
            }

            return KaFirTypeParameterSymbol(firSymbol, analysisSession)
        }

        fun buildClassLikeSymbolByClassId(classId: ClassId): KaClassLikeSymbol? {
			log.debug(">>> Entering buildClassLikeSymbolByClassId(classId={})", classId)
            val firClassLikeSymbol = firProvider.getClassLikeSymbolByClassId(classId) ?: return null
			log.debug("<<< Exiting buildClassLikeSymbolByClassId(classId={})", classId)
            return buildClassLikeSymbol(firClassLikeSymbol)
        }

        fun buildClassLikeSymbolByLookupTag(lookupTag: ConeClassLikeLookupTag): KaClassLikeSymbol? {
			log.debug(">>> Entering buildClassLikeSymbolByLookupTag(lookupTag={})", lookupTag)
            val firClassLikeSymbol = lookupTag.toSymbol(analysisSession.firSession) ?: return null
			log.debug("<<< Exiting buildClassLikeSymbolByLookupTag(lookupTag={})", lookupTag)
            return buildClassLikeSymbol(firClassLikeSymbol)
        }
    }

    inner class FunctionSymbolBuilder {
        fun buildFunctionSymbol(firSymbol: FirFunctionSymbol<*>): KaFunctionSymbol = when (firSymbol) {
			log.debug(">>> Entering buildFunctionSymbol(firSymbol={})", firSymbol)
            is FirNamedFunctionSymbol -> {
                if (firSymbol.origin == FirDeclarationOrigin.SamConstructor) {
                    buildSamConstructorSymbol(firSymbol)
                } else {
                    buildNamedFunctionSymbol(firSymbol)
                }
            }
            is FirConstructorSymbol -> buildConstructorSymbol(firSymbol)
            is FirAnonymousFunctionSymbol -> buildAnonymousFunctionSymbol(firSymbol)
            is FirPropertyAccessorSymbol -> buildPropertyAccessorSymbol(firSymbol)
            else -> throwUnexpectedElementError(firSymbol)
			log.debug("<<< Exiting buildFunctionSymbol(firSymbol={})", firSymbol)
        }

        fun buildFunctionSignature(fir: FirFunctionSymbol<*>): KaFunctionSignature<KaFunctionSymbol> {
			log.debug(">>> Entering buildFunctionSignature(fir={})", fir)
            if (fir is FirNamedFunctionSymbol && fir.origin != FirDeclarationOrigin.SamConstructor)
                return buildNamedFunctionSignature(fir)

			log.debug("<<< Exiting throwUnexpectedElementError(element={})", element)
            return with(analysisSession) { buildFunctionSymbol(fir).asSignature() }
        }

        fun buildNamedFunctionSymbol(firSymbol: FirNamedFunctionSymbol): KaNamedFunctionSymbol {
			log.debug(">>> Entering buildNamedFunctionSymbol(firSymbol={})", firSymbol)
            firSymbol.fir.unwrapSubstitutionOverrideIfNeeded()?.let {
                return buildNamedFunctionSymbol(it.symbol)
            }

            if (firSymbol.dispatchReceiverType?.contains { it is ConeStubType } == true) {
                return buildNamedFunctionSymbol(
                    firSymbol.originalIfFakeOverride()
                        ?: errorWithFirSpecificEntries("Stub type in real declaration", fir = firSymbol.fir)
                )
            }

            firSymbol.unwrapImportedFromObjectOrStatic(::buildNamedFunctionSymbol)?.let { return it }

            check(firSymbol.origin != FirDeclarationOrigin.SamConstructor)
			log.debug("<<< Exiting buildNamedFunctionSymbol(firSymbol={})", firSymbol)
            return KaFirNamedFunctionSymbol(firSymbol, analysisSession)
        }

        fun buildNamedFunctionSignature(firSymbol: FirNamedFunctionSymbol): KaFunctionSignature<KaNamedFunctionSymbol> {
			log.debug(">>> Entering buildNamedFunctionSignature(firSymbol={})", firSymbol)
			log.debug("<<< Exiting buildNamedFunctionSignature(firSymbol={})", firSymbol)
            return KaFirFunctionSubstitutorBasedSignature(analysisSession.token, firSymbol, analysisSession.firSymbolBuilder)
        }

        fun buildAnonymousFunctionSymbol(firSymbol: FirAnonymousFunctionSymbol): KaAnonymousFunctionSymbol {
			log.debug(">>> Entering buildAnonymousFunctionSymbol(firSymbol={})", firSymbol)
			log.debug("<<< Exiting buildAnonymousFunctionSymbol(firSymbol={})", firSymbol)
            return KaFirAnonymousFunctionSymbol(firSymbol, analysisSession)
        }

        fun buildConstructorSymbol(firSymbol: FirConstructorSymbol): KaConstructorSymbol {
			log.debug(">>> Entering buildConstructorSymbol(firSymbol={})", firSymbol)
            val unwrapped = firSymbol.fir.unwrapSubstitutionOverrideIfNeeded()?.symbol ?: firSymbol
			log.debug("<<< Exiting buildConstructorSymbol(firSymbol={})", firSymbol)
            return KaFirConstructorSymbol(unwrapped, analysisSession)
        }

        fun buildSamConstructorSymbol(firSymbol: FirNamedFunctionSymbol): KaSamConstructorSymbol {
			log.debug(">>> Entering buildSamConstructorSymbol(firSymbol={})", firSymbol)
            check(firSymbol.origin == FirDeclarationOrigin.SamConstructor)
			log.debug("<<< Exiting buildSamConstructorSymbol(firSymbol={})", firSymbol)
            return KaFirSamConstructorSymbol(firSymbol, analysisSession)
        }

        fun buildPropertyAccessorSymbol(firSymbol: FirPropertyAccessorSymbol): KaPropertyAccessorSymbol {
			log.debug(">>> Entering buildPropertyAccessorSymbol(firSymbol={})", firSymbol)
            val propertySymbol = variableBuilder.buildVariableSymbol(firSymbol.propertySymbol)
            requireWithAttachment(
                propertySymbol is KaPropertySymbol,
                { "Unexpected property symbol type: ${propertySymbol::class.simpleName}" },
            ) {
                withFirSymbolEntry("propertySymbol", firSymbol.propertySymbol)
            }

            val accessorSymbol = if (firSymbol.isGetter) propertySymbol.getter else propertySymbol.setter
            requireWithAttachment(
                accessorSymbol != null,
                { "Inconsistent state: property accessor is null while property symbol is not null" },
            ) {
                withFirSymbolEntry("propertySymbol", firSymbol.propertySymbol)
            }

			log.debug("<<< Exiting buildPropertyAccessorSymbol(firSymbol={})", firSymbol)
            return accessorSymbol
        }
    }

    inner class VariableSymbolBuilder {
        fun buildVariableSymbol(firSymbol: FirVariableSymbol<*>): KaVariableSymbol = when (firSymbol) {
			log.debug(">>> Entering buildVariableSymbol(firSymbol={})", firSymbol)
            is FirErrorPropertySymbol -> buildErrorVariableSymbol(firSymbol)
            is FirPropertySymbol -> when (firSymbol) {
                is FirLocalPropertySymbol -> buildLocalVariableSymbol(firSymbol)
                is FirSyntheticPropertySymbol -> buildSyntheticJavaPropertySymbol(firSymbol)
                else -> buildPropertySymbol(firSymbol)
				log.debug(">>> Entering buildErrorVariableSymbol(firSymbol={})", firSymbol)
				log.debug("<<< Exiting buildErrorVariableSymbol(firSymbol={})", firSymbol)
            }
            is FirValueParameterSymbol -> buildParameterSymbol(firSymbol)
            is FirFieldSymbol -> buildFieldSymbol(firSymbol)
            is FirEnumEntrySymbol -> buildEnumEntrySymbol(firSymbol) // TODO enum entry should not be callable
            is FirBackingFieldSymbol -> buildBackingFieldSymbol(firSymbol)
            is FirDelegateFieldSymbol -> throwUnexpectedElementError(firSymbol)
			log.debug("<<< Exiting buildVariableSymbol(firSymbol={})", firSymbol)
        }

        fun buildVariableLikeSignature(firSymbol: FirVariableSymbol<*>): KaVariableSignature<KaVariableSymbol> {
			log.debug(">>> Entering buildVariableLikeSignature(firSymbol={})", firSymbol)
            if (firSymbol is FirRegularPropertySymbol && firSymbol !is FirSyntheticPropertySymbol) {
			log.debug("<<< Exiting buildVariableLikeSignature(firSymbol={})", firSymbol)
                return buildPropertySignature(firSymbol)
            }

            return with(analysisSession) { buildVariableSymbol(firSymbol).asSignature() }
        }

        fun buildPropertySymbol(firSymbol: FirPropertySymbol): KaVariableSymbol {
			log.debug(">>> Entering buildPropertySymbol(firSymbol={})", firSymbol)
            checkRequirementForBuildingSymbol<KaKotlinPropertySymbol>(firSymbol, firSymbol is FirRegularPropertySymbol)
            checkRequirementForBuildingSymbol<KaKotlinPropertySymbol>(firSymbol, firSymbol !is FirSyntheticPropertySymbol)

            firSymbol.fir.unwrapSubstitutionOverrideIfNeeded()?.let {
                return buildVariableSymbol(it.symbol)
            }

            firSymbol.unwrapImportedFromObjectOrStatic(::buildPropertySymbol)?.let { return it }

			log.debug("<<< Exiting buildPropertySymbol(firSymbol={})", firSymbol)
            return KaFirKotlinPropertySymbol.create(firSymbol, analysisSession)
        }

        fun buildPropertySignature(firSymbol: FirPropertySymbol): KaVariableSignature<KaVariableSymbol> {
			log.debug(">>> Entering buildPropertySignature(firSymbol={})", firSymbol)
            firSymbol.lazyResolveToPhase(FirResolvePhase.IMPLICIT_TYPES_BODY_RESOLVE)
			log.debug("<<< Exiting buildPropertySignature(firSymbol={})", firSymbol)
            return KaFirVariableSubstitutorBasedSignature(analysisSession.token, firSymbol, analysisSession.firSymbolBuilder)
        }

        fun buildLocalVariableSymbol(firSymbol: FirPropertySymbol): KaLocalVariableSymbol {
			log.debug(">>> Entering buildLocalVariableSymbol(firSymbol={})", firSymbol)
			log.debug("<<< Exiting buildLocalVariableSymbol(firSymbol={})", firSymbol)
            return KaFirLocalVariableSymbol(firSymbol, analysisSession)
        }

        fun buildErrorVariableSymbol(firSymbol: FirErrorPropertySymbol): KaLocalVariableSymbol {
			log.debug(">>> Entering buildErrorVariableSymbol(firSymbol={})", firSymbol)
			log.debug("<<< Exiting buildErrorVariableSymbol(firSymbol={})", firSymbol)
            return KaFirErrorVariableSymbol(firSymbol, analysisSession)
        }

        fun buildSyntheticJavaPropertySymbol(firSymbol: FirSyntheticPropertySymbol): KaSyntheticJavaPropertySymbol {
			log.debug(">>> Entering buildSyntheticJavaPropertySymbol(firSymbol={})", firSymbol)
			log.debug("<<< Exiting buildSyntheticJavaPropertySymbol(firSymbol={})", firSymbol)
            return KaFirSyntheticJavaPropertySymbol(firSymbol, analysisSession)
        }

        fun buildParameterSymbol(firSymbol: FirValueParameterSymbol): KaParameterSymbol = when (firSymbol.fir.valueParameterKind) {
			log.debug(">>> Entering buildParameterSymbol(firSymbol={})", firSymbol)
            FirValueParameterKind.Regular -> buildValueParameterSymbol(firSymbol)
            FirValueParameterKind.ContextParameter, FirValueParameterKind.LegacyContextReceiver -> buildContextParameterSymbol(firSymbol)
			log.debug("<<< Exiting buildParameterSymbol(firSymbol={})", firSymbol)
        }

        fun buildValueParameterSymbol(firSymbol: FirValueParameterSymbol): KaValueParameterSymbol {
			log.debug(">>> Entering buildValueParameterSymbol(firSymbol={})", firSymbol)
            requireWithAttachment(
                firSymbol.fir.valueParameterKind == FirValueParameterKind.Regular,
                { "${FirValueParameterKind.Regular} is expected, but found ${firSymbol.fir.valueParameterKind}" },
            ) {
                withFirSymbolEntry("symbol", firSymbol)
            }


            val functionSymbol = firSymbol.containingDeclarationSymbol

            (functionSymbol as? FirFunctionSymbol)?.fir?.unwrapSubstitutionOverrideIfNeeded()?.let { unwrappedFunction ->
                val originalIndex = functionSymbol.valueParameterSymbols.indexOf(firSymbol)
                if (originalIndex == -1) {
                    errorWithAttachment("Containing function doesn't have the corresponding parameter") {
                        withFirSymbolEntry("valueParameter", firSymbol)
                        withFirSymbolEntry("function", functionSymbol)
                    }
                }

                val unwrappedParameter = unwrappedFunction.symbol.valueParameterSymbols[originalIndex]
                return buildValueParameterSymbol(unwrappedParameter)
            }

            return when (functionSymbol) {
                is FirPropertyAccessorSymbol if functionSymbol.fir is FirDefaultPropertyAccessor -> {
                    val owner = functionBuilder.buildPropertyAccessorSymbol(functionSymbol)
                    requireWithAttachment(
                        owner is KaFirDefaultPropertySetterSymbol,
                        { "Unexpected owner type: ${owner::class.simpleName}" }
                    ) {
                        withFirSymbolEntry("function", functionSymbol)
                    }

                    KaFirDefaultSetterValueParameter(owner)
                }

                else -> KaFirValueParameterSymbol(firSymbol, analysisSession)
            }
			log.debug("<<< Exiting buildValueParameterSymbol(firSymbol={})", firSymbol)
        }

        fun buildContextParameterSymbol(firSymbol: FirValueParameterSymbol): KaContextParameterSymbol {
			log.debug(">>> Entering buildContextParameterSymbol(firSymbol={})", firSymbol)
            requireWithAttachment(
                firSymbol.fir.valueParameterKind != FirValueParameterKind.Regular,
                { "${FirValueParameterKind.Regular} is not expected" },
            ) {
                withFirSymbolEntry("symbol", firSymbol)
            }

            val callableSymbol = firSymbol.containingDeclarationSymbol as? FirCallableSymbol<*>
            callableSymbol?.fir?.unwrapSubstitutionOverrideIfNeeded()?.let { unwrappedCallable ->
                val originalIndex = callableSymbol.fir.contextParameters.indexOf(firSymbol.fir)
                if (originalIndex == -1) {
                    errorWithAttachment("Containing callable doesn't have the corresponding parameter") {
                        withFirSymbolEntry("contextParameter", firSymbol)
                        withFirSymbolEntry("callable", callableSymbol)
                    }
                }

                val unwrappedParameter = unwrappedCallable.contextParameters[originalIndex]
			log.debug("<<< Exiting buildContextParameterSymbol(firSymbol={})", firSymbol)
                return buildContextParameterSymbol(unwrappedParameter.symbol)
            }

            return KaFirContextParameterSymbol(firSymbol, analysisSession)
        }

        fun buildFieldSymbol(firSymbol: FirFieldSymbol): KaJavaFieldSymbol {
			log.debug(">>> Entering buildFieldSymbol(firSymbol={})", firSymbol)
            firSymbol.unwrapImportedFromObjectOrStatic(::buildFieldSymbol)?.let { return it }
            firSymbol.fir.unwrapSubstitutionOverrideIfNeeded()?.let { return buildFieldSymbol(it.symbol) }

            checkRequirementForBuildingSymbol<KaFirJavaFieldSymbol>(
                firSymbol,
                firSymbol.fir.isJavaFieldOrFakeOverrideOfJavaField()
            )
			log.debug("<<< Exiting buildFieldSymbol(firSymbol={})", firSymbol)
            return KaFirJavaFieldSymbol(firSymbol, analysisSession)
        }

        fun buildBackingFieldSymbol(firSymbol: FirBackingFieldSymbol): KaBackingFieldSymbol {
			log.debug(">>> Entering buildBackingFieldSymbol(firSymbol={})", firSymbol)
            val propertySymbol = buildPropertySymbol(firSymbol.propertySymbol)
            requireWithAttachment(
                propertySymbol is KaPropertySymbol,
                { "Inconsistent state: property symbol is not a ${KaPropertySymbol::class.simpleName}" },
            ) {
                withFirSymbolEntry("property", propertySymbol.firSymbol)
                withFirSymbolEntry("backingField", firSymbol)
            }

            val backingFieldSymbol = propertySymbol.backingFieldSymbol
            requireWithAttachment(
                backingFieldSymbol != null,
                { "Inconsistent state: backing field symbol is null" },
            ) {
                withFirSymbolEntry("property", propertySymbol.firSymbol)
                withFirSymbolEntry("backingField", firSymbol)
            }

			log.debug("<<< Exiting buildBackingFieldSymbol(firSymbol={})", firSymbol)
            return backingFieldSymbol
        }

        private fun FirField.isJavaFieldOrFakeOverrideOfJavaField(): Boolean = when (this) {
			log.debug(">>> Entering isJavaFieldOrFakeOverrideOfJavaField()")
            is FirJavaField -> true
            is FirFieldImpl -> {
                // KT-75894: not just type substitution, but intersection is possible too.
                (this as FirField).originalIfFakeOverride()?.isJavaFieldOrFakeOverrideOfJavaField() == true
            }
            else -> throwUnexpectedElementError(this)
			log.debug("<<< Exiting isJavaFieldOrFakeOverrideOfJavaField()")
        }
    }

    inner class CallableSymbolBuilder {
        fun buildCallableSymbol(firSymbol: FirCallableSymbol<*>): KaCallableSymbol = when (firSymbol) {
			log.debug(">>> Entering buildCallableSymbol(firSymbol={})", firSymbol)
            is FirPropertyAccessorSymbol -> functionBuilder.buildPropertyAccessorSymbol(firSymbol)
            is FirFunctionSymbol<*> -> functionBuilder.buildFunctionSymbol(firSymbol)
            is FirVariableSymbol<*> -> variableBuilder.buildVariableSymbol(firSymbol)
            else -> throwUnexpectedElementError(firSymbol)
			log.debug("<<< Exiting buildCallableSymbol(firSymbol={})", firSymbol)
        }

        fun buildCallableSignature(firSymbol: FirCallableSymbol<*>): KaCallableSignature<KaCallableSymbol> = when (firSymbol) {
			log.debug(">>> Entering buildCallableSignature(firSymbol={})", firSymbol)
            is FirPropertyAccessorSymbol -> with(analysisSession) { functionBuilder.buildPropertyAccessorSymbol(firSymbol).asSignature() }
            is FirFunctionSymbol<*> -> functionBuilder.buildFunctionSignature(firSymbol)
            is FirVariableSymbol<*> -> variableBuilder.buildVariableLikeSignature(firSymbol)
            else -> throwUnexpectedElementError(firSymbol)
			log.debug("<<< Exiting buildCallableSignature(firSymbol={})", firSymbol)
        }


        fun buildExtensionReceiverSymbol(firSymbol: FirReceiverParameterSymbol): KaReceiverParameterSymbol? {
			log.debug(">>> Entering buildExtensionReceiverSymbol(firSymbol={})", firSymbol)
            val referencedSymbol = firSymbol.containingDeclarationSymbol
            if (referencedSymbol is FirCallableSymbol && referencedSymbol.fir.receiverParameter != null) {
			log.debug("<<< Exiting buildExtensionReceiverSymbol(firSymbol={})", firSymbol)
                return buildCallableSymbol(referencedSymbol).receiverParameter
            }
            return null
        }
    }

    inner class TypeBuilder {
        fun buildKtType(coneType: ConeKotlinType): KaType = when (coneType) {
			log.debug(">>> Entering buildKtType(coneType={})", coneType)
            is ConeClassLikeTypeImpl -> when {
                coneType.lookupTag.toSymbol(rootSession) == null -> {
                    KaFirClassErrorType(
                        coneType = coneType,
                        coneDiagnostic = ConeUnresolvedSymbolError(coneType.lookupTag.classId),
                        builder = this@KaSymbolByFirBuilder
                    )
					log.debug("buildKtType(coneType={}): coneDiagnostic → {}", coneType, coneDiagnostic)
					log.debug("buildKtType(coneType={}): builder → {}", coneType, builder)
                }
                hasFunctionalClassId(coneType) -> KaFirFunctionType(coneType, this@KaSymbolByFirBuilder)
                else -> KaFirUsualClassType(coneType, this@KaSymbolByFirBuilder)
            }

            is ConeTypeParameterType -> KaFirTypeParameterType(coneType, this@KaSymbolByFirBuilder)
            is ConeErrorType -> when (val diagnostic = coneType.diagnostic) {
                is ConeUnresolvedError, is ConeUnmatchedTypeArgumentsError -> {
                    KaFirClassErrorType(coneType, diagnostic, this@KaSymbolByFirBuilder)
                }

                else -> KaFirErrorType(coneType, this@KaSymbolByFirBuilder)
            }

            is ConeDynamicType -> KaFirDynamicType(coneType, this@KaSymbolByFirBuilder)
            is ConeFlexibleType -> KaFirFlexibleType(coneType, this@KaSymbolByFirBuilder)
            is ConeIntersectionType -> KaFirIntersectionType(coneType, this@KaSymbolByFirBuilder)
            is ConeDefinitelyNotNullType -> KaFirDefinitelyNotNullType(coneType, this@KaSymbolByFirBuilder)
            is ConeCapturedType -> KaFirCapturedType(coneType, this@KaSymbolByFirBuilder)
            is ConeIntegerLiteralType -> buildKtType(coneType.getApproximatedType())

            is ConeTypeVariableType -> {
                val diagnostic = when (val typeParameter = coneType.typeConstructor.originalTypeParameter) {
                    null -> ConeSimpleDiagnostic("Cannot infer parameter type for ${coneType.typeConstructor.debugName}")
                    else -> ConeCannotInferTypeParameterType((typeParameter as ConeTypeParameterLookupTag).typeParameterSymbol)
                }

                buildKtType(ConeErrorType(diagnostic, isUninferredParameter = true, attributes = coneType.attributes))
            }

            else -> throwUnexpectedElementError(coneType)
			log.debug("<<< Exiting buildKtType(coneType={})", coneType)
        }

        private fun hasFunctionalClassId(coneType: ConeClassLikeTypeImpl): Boolean {
			log.debug(">>> Entering hasFunctionalClassId(coneType={})", coneType)
            // Avoid expansion of `coneType` when checking if it is a function type. Otherwise, a type alias pointing to a function type
            // will be treated as a function type itself. Then, `TypeBuilder` will build a `KaFirFunctionType` instead of a
            // `KaFirUsualClassType` to represent the type alias.
            //
            // If we have such a type alias pointing to a function type, it is most likely the abbreviation of an expanded function type. An
            // abbreviation shouldn't be expanded, and so there shouldn't be any implicit expansion here.
			log.debug("<<< Exiting hasFunctionalClassId(coneType={})", coneType)
			log.debug(">>> Entering throwUnexpectedElementError(element={})", element)
            return coneType.functionTypeKind(analysisSession.resolutionFacade.useSiteFirSession, expandTypeAliases = false) != null
        }

        fun buildKtType(coneType: FirTypeRef): KaType = buildKtType(coneType.coneType)

        fun buildTypeProjection(coneType: ConeTypeProjection): KaTypeProjection = when (coneType) {
			log.debug(">>> Entering buildTypeProjection(coneType={})", coneType)
            is ConeStarProjection -> KaBaseStarTypeProjection(token)
            is ConeKotlinTypeProjection -> KaBaseTypeArgumentWithVariance(
                buildKtType(coneType.type),
                coneType.kind.toVariance(),
                token,
            )
			log.debug("<<< Exiting buildTypeProjection(coneType={})", coneType)
        }

        fun buildSubstitutor(substitutor: ConeSubstitutor): KaSubstitutor = when (substitutor) {
			log.debug(">>> Entering buildSubstitutor(substitutor={})", substitutor)
            ConeSubstitutor.Empty -> KaFirEmptySubstitutor(token)
            is ConeSubstitutorByMap -> KaFirMapBackedSubstitutor(substitutor, this@KaSymbolByFirBuilder)
            is ChainedSubstitutor -> KaFirChainedSubstitutor(substitutor, this@KaSymbolByFirBuilder)
            else -> KaFirGenericSubstitutor(substitutor, this@KaSymbolByFirBuilder)
			log.debug("<<< Exiting buildSubstitutor(substitutor={})", substitutor)
        }
    }

    /**
     * We shouldn't expose imported callables as they may have different [org.jetbrains.kotlin.name.CallableId]s
     * than the original callables.
     * Resolved FIR has explicitly declared original objects receivers instead of such synthetic callables.
     */
    private inline fun <reified T : FirCallableSymbol<*>, R> T.unwrapImportedFromObjectOrStatic(builder: (T) -> R): R? {
        return if (origin == FirDeclarationOrigin.ImportedFromObjectOrStatic) {
            val originalSymbol = fir.importedFromObjectOrStaticData!!.original.symbol
            // The symbol has to be the same type as it is just a copy with possibly different `CallableId`
            builder(originalSymbol as T)
        } else {
            null
        }
    }

    /**
     * N.B. This functions lifts only a single layer of SUBSTITUTION_OVERRIDE at a time.
     */
    private inline fun <reified T : FirCallableDeclaration> T.unwrapSubstitutionOverrideIfNeeded(): T? {
        unwrapUseSiteSubstitutionOverride()?.let { return it }

        unwrapInheritanceSubstitutionOverrideIfNeeded()?.let { return it }

        return null
    }

    /**
     * Use-site substitution override happens in situations like this:
     *
     * ```
     * interface List<A> { fun get(i: Int): A }
     *
     * fun take(list: List<String>) {
     *   list.get(10) // this call
     * }
     * ```
     *
     * In FIR, `List::get` symbol in the example will be a substitution override with a `String` instead of `A`.
     * We want to lift such substitution overrides.
     *
     * @receiver A declaration that needs to be unwrapped.
     * @return An unsubstituted declaration ([originalForSubstitutionOverride]]) if [this] is a use-site substitution override.
     */
    private inline fun <reified T : FirCallableDeclaration> T.unwrapUseSiteSubstitutionOverride(): T? {
		log.debug(">>> Entering unwrapUseSiteSubstitutionOverride()")
        val originalDeclaration = originalForSubstitutionOverride ?: return null
		log.debug("<<< Exiting unwrapUseSiteSubstitutionOverride()")
        return originalDeclaration.takeIf { this.origin is FirDeclarationOrigin.SubstitutionOverride.CallSite }
    }

    /**
     * We want to unwrap a SUBSTITUTION_OVERRIDE wrapper if it doesn't affect the declaration's signature in any way. If the signature
     * is somehow changed, then we want to keep the wrapper.
     *
     * Such substitute overrides happen because of inheritance.
     *
     * If the declaration references only its own type parameters, or parameters from the outer declarations, then
     * we consider that it's signature will not be changed by the SUBSTITUTION_OVERRIDE, so the wrapper can be unwrapped.
     *
     * This have a few caveats when it comes to the inner classes. TODO Provide a reference to some more in-detail description of that.
     *
     * @receiver A declaration that needs to be unwrapped.
     * @return An unsubstituted declaration ([originalForSubstitutionOverride]]) if it exists and if it does not have any change
     * in signature; `null` otherwise.
     */
    private inline fun <reified T : FirCallableDeclaration> T.unwrapInheritanceSubstitutionOverrideIfNeeded(): T? {
		log.debug(">>> Entering unwrapInheritanceSubstitutionOverrideIfNeeded()")
        if (this is FirConstructor && typeAliasConstructorInfo?.typeAliasSymbol != null) {
            // we don't want to unwrap typealiased constructors
            // because they are stable from the substitution standpoint
            // and can be properly handled by KaSymbols
            return null
        }

        val containingClass = getContainingClass() ?: return null
        val originalDeclaration = originalForSubstitutionOverride ?: return null

        val allowedTypeParameters = buildSet {
            // declaration's own parameters
            originalDeclaration.typeParameters.mapTo(this) { it.symbol.toLookupTag() }

            // captured outer parameters
            containingClass.typeParameters.mapNotNullTo(this) {
                (it as? FirOuterClassTypeParameterRef)?.symbol?.toLookupTag()
            }
        }

        val usedTypeParameters = collectReferencedTypeParameters(originalDeclaration)

        return if (allowedTypeParameters.containsAll(usedTypeParameters)) {
            originalDeclaration
        } else {
            null
        }
		log.debug("<<< Exiting unwrapInheritanceSubstitutionOverrideIfNeeded()")
    }

    companion object {
        private fun throwUnexpectedElementError(element: FirBasedSymbol<*>): Nothing {
            errorWithAttachment("Unexpected ${element::class.simpleName}") {
                withFirSymbolEntry("firSymbol", element)
            }
        }

        private fun throwUnexpectedElementError(element: FirElement): Nothing {
            errorWithAttachment("Unexpected ${element::class.simpleName}") {
                withFirEntry("firElement", element)
            }
        }

        private fun throwUnexpectedElementError(element: ConeKotlinType): Nothing {
            errorWithAttachment("Unexpected ${element::class.simpleName}") {
                withConeTypeEntry("coneType", element)
            }
        }

        @OptIn(ExperimentalContracts::class)
        private inline fun <reified S : KaSymbol> checkRequirementForBuildingSymbol(
            firSymbol: FirBasedSymbol<*>,
            requirement: Boolean,
        ) {
			log.debug(">>> Entering checkRequirementForBuildingSymbol(firSymbol={},requirement={})", firSymbol, requirement)
            contract {
                returns() implies requirement
				log.debug("<<< Exiting checkRequirementForBuildingSymbol(firSymbol={},requirement={})", firSymbol, requirement)
            }
            require(requirement) {
                val renderedSymbol = FirRenderer.withResolvePhase().renderElementWithTypeAsString(firSymbol.fir)
                "Cannot build ${S::class.simpleName} for $renderedSymbol}"
            }
        }
    }
}

internal fun FirElement.buildSymbol(builder: KaSymbolByFirBuilder): KaSymbol? = (this as? FirDeclaration)?.symbol?.let(builder::buildSymbol)
internal fun FirDeclaration.buildSymbol(builder: KaSymbolByFirBuilder): KaSymbol = builder.buildSymbol(symbol)
internal fun FirBasedSymbol<*>.buildSymbol(builder: KaSymbolByFirBuilder): KaSymbol = builder.buildSymbol(this)

private fun collectReferencedTypeParameters(declaration: FirCallableDeclaration): Set<ConeTypeParameterLookupTag> {
	log.debug(">>> Entering collectReferencedTypeParameters(declaration={})", declaration)
    val allUsedTypeParameters = mutableSetOf<ConeTypeParameterLookupTag>()

	log.debug("<<< Exiting collectReferencedTypeParameters(declaration={})", declaration)
    declaration.accept(object : FirVisitorVoid() {
        override fun visitElement(element: FirElement) {
			log.debug(">>> Entering visitElement(element={})", element)
            element.acceptChildren(this)
			log.debug("<<< Exiting visitElement(element={})", element)
        }

        override fun visitNamedFunction(namedFunction: FirNamedFunction) {
			log.debug(">>> Entering visitNamedFunction(namedFunction={})", namedFunction)
            namedFunction.typeParameters.forEach { it.accept(this) }

            namedFunction.receiverParameter?.accept(this)
            namedFunction.contextParameters.forEach { it.returnTypeRef.accept(this) }
            namedFunction.valueParameters.forEach { it.returnTypeRef.accept(this) }
            namedFunction.returnTypeRef.accept(this)
			log.debug("<<< Exiting visitNamedFunction(namedFunction={})", namedFunction)
        }

        override fun visitProperty(property: FirProperty) {
			log.debug(">>> Entering visitProperty(property={})", property)
            property.typeParameters.forEach { it.accept(this) }

            property.receiverParameter?.accept(this)
            property.contextParameters.forEach { it.returnTypeRef.accept(this) }
            property.returnTypeRef.accept(this)
			log.debug("<<< Exiting visitProperty(property={})", property)
        }

        override fun visitReceiverParameter(receiverParameter: FirReceiverParameter) {
			log.debug(">>> Entering visitReceiverParameter(receiverParameter={})", receiverParameter)
            receiverParameter.typeRef.accept(this)
			log.debug("<<< Exiting visitReceiverParameter(receiverParameter={})", receiverParameter)
        }

        override fun visitResolvedTypeRef(resolvedTypeRef: FirResolvedTypeRef) {
			log.debug(">>> Entering visitResolvedTypeRef(resolvedTypeRef={})", resolvedTypeRef)
            super.visitResolvedTypeRef(resolvedTypeRef)

            handleTypeRef(resolvedTypeRef)
			log.debug("<<< Exiting visitResolvedTypeRef(resolvedTypeRef={})", resolvedTypeRef)
        }

        private fun handleTypeRef(resolvedTypeRef: FirResolvedTypeRef) {
			log.debug(">>> Entering handleTypeRef(resolvedTypeRef={})", resolvedTypeRef)
            val resolvedType = resolvedTypeRef.coneType

            resolvedType.forEachType {
                if (it is ConeTypeParameterType) {
                    allUsedTypeParameters.add(it.lookupTag)
                }
            }
			log.debug("<<< Exiting handleTypeRef(resolvedTypeRef={})", resolvedTypeRef)
        }
    })

    return allUsedTypeParameters
}
