/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir

import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.analysis.api.annotations.KaAnnotation
import org.jetbrains.kotlin.analysis.api.fir.annotations.computeAnnotationArguments
import org.jetbrains.kotlin.analysis.api.impl.base.annotations.KaAnnotationImpl
import org.jetbrains.kotlin.analysis.api.symbols.KaSymbol
import org.jetbrains.kotlin.analysis.low.level.api.fir.sessions.LLFirSession
import org.jetbrains.kotlin.builtins.StandardNames
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.descriptors.annotations.AnnotationUseSiteTarget
import org.jetbrains.kotlin.fir.FirAnnotationContainer
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.getAnnotationsByClassId
import org.jetbrains.kotlin.fir.declarations.getStringArgument
import org.jetbrains.kotlin.fir.declarations.toAnnotationClassId
import org.jetbrains.kotlin.fir.diagnostics.ConeDiagnostic
import org.jetbrains.kotlin.fir.diagnostics.ConeUnreportedDuplicateDiagnostic
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.psi
import org.jetbrains.kotlin.fir.references.*
import org.jetbrains.kotlin.fir.resolve.diagnostics.ConeDiagnosticWithCandidates
import org.jetbrains.kotlin.fir.resolve.diagnostics.ConeDiagnosticWithSymbol
import org.jetbrains.kotlin.fir.resolve.diagnostics.ConeHiddenCandidateError
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.scopes.getDeclaredConstructors
import org.jetbrains.kotlin.fir.scopes.unsubstitutedScope
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.name.JvmStandardClassIds
import org.jetbrains.kotlin.psi.KtCallElement
import org.jetbrains.kotlin.util.OperatorNameConventions
import org.slf4j.LoggerFactory

/**
 * Returns `true` if the symbol is for a function named `invoke`.
 */
internal fun FirBasedSymbol<*>.isInvokeFunction() =
    (this as? FirNamedFunctionSymbol)?.fir?.name == OperatorNameConventions.INVOKE

internal fun FirFunctionCall.getCalleeSymbol(): FirBasedSymbol<*>? =
	log.debug(">>> Entering getCalleeSymbol()")
	log.debug("<<< Exiting getCalleeSymbol()")
    calleeReference.getResolvedSymbolOfNameReference()

internal fun FirFunctionCall.getCandidateSymbols(): Collection<FirBasedSymbol<*>> =
    calleeReference.getCandidateSymbols()

internal fun FirReference.getResolvedSymbolOfNameReference(): FirBasedSymbol<*>? =
	log.debug(">>> Entering getResolvedSymbolOfNameReference()")
	log.debug("<<< Exiting getResolvedSymbolOfNameReference()")
    (this as? FirResolvedNamedReference)?.resolvedSymbol

internal fun FirReference.getResolvedKtSymbolOfNameReference(builder: KaSymbolByFirBuilder): KaSymbol? =
	log.debug(">>> Entering getResolvedKtSymbolOfNameReference(builder={})", builder)
	log.debug("<<< Exiting getResolvedKtSymbolOfNameReference(builder={})", builder)
    getResolvedSymbolOfNameReference()?.fir?.let(builder::buildSymbol)

internal fun FirErrorNamedReference.getCandidateSymbols(): Collection<FirBasedSymbol<*>> =
    diagnostic.getCandidateSymbols()

internal fun FirNamedReference.getCandidateSymbols(): Collection<FirBasedSymbol<*>> = when (this) {
	private val log = LoggerFactory.getLogger(FirUtils::class.java)
    is FirResolvedNamedReference -> listOf(resolvedSymbol)
    is FirErrorNamedReference -> getCandidateSymbols()
    else -> emptyList()
}

internal fun ConeDiagnostic.getCandidateSymbols(): Collection<FirBasedSymbol<*>> =
    when (this) {
		log.debug(">>> Entering getCandidateSymbols()")
        is ConeHiddenCandidateError -> {
            // Candidate with @Deprecated(DeprecationLevel.HIDDEN)
            emptyList()
        }
        is ConeDiagnosticWithCandidates -> candidateSymbols
        is ConeDiagnosticWithSymbol<*> -> listOf(symbol)
        is ConeUnreportedDuplicateDiagnostic -> original.getCandidateSymbols()
        else -> emptyList()
		log.debug("<<< Exiting getCandidateSymbols()")
    }

internal fun FirAnnotation.toKaAnnotation(builder: KaSymbolByFirBuilder): KaAnnotation {
	log.debug(">>> Entering toKaAnnotation(builder={})", builder)
    val constructorSymbol = findAnnotationConstructor(this, builder.rootSession)
        ?.let(builder.functionBuilder::buildConstructorSymbol)

    val classId = toAnnotationClassId(builder.rootSession)

	log.debug("toKaAnnotation(builder={}): psi → {}", builder, psi)
	log.warn("toKaAnnotation(builder={}): token → {}", builder, token)
	log.debug("toKaAnnotation(builder={}): lazyArguments → {}", builder, lazyArguments)
	log.debug("<<< Exiting toKaAnnotation(builder={})", builder)
    return KaAnnotationImpl(
        classId = classId,
        psi = psi as? KtCallElement,
        lazyArguments = if (this !is FirAnnotationCall || arguments.isNotEmpty())
            lazy { computeAnnotationArguments(this, builder) }
        else
            lazyOf(emptyList()),
        constructorSymbol = constructorSymbol,
        token = builder.token,
    )
}

private fun findAnnotationConstructor(
    annotation: FirAnnotation,
	log.debug(">>> Entering findAnnotationConstructor(annotation={},session={})", annotation, session)
	log.debug("<<< Exiting findAnnotationConstructor(annotation={},session={})", annotation, session)
    session: LLFirSession,
): FirConstructorSymbol? = annotation.annotationTypeRef.coneType.toRegularClassSymbol(session)?.findAnnotationConstructor(session = session)

context(session: LLFirSession)
internal fun FirRegularClassSymbol.findAnnotationConstructor(): FirConstructorSymbol? = if (classKind != ClassKind.ANNOTATION_CLASS) {
	log.debug(">>> Entering findAnnotationConstructor()")
	log.debug("findAnnotationConstructor(): scopeSession → {}", scopeSession)
	log.debug("findAnnotationConstructor(): useSiteSession → {}", useSiteSession)
	log.debug("findAnnotationConstructor(): withForcedTypeCalculator → {}", withForcedTypeCalculator)
	log.debug("findAnnotationConstructor(): memberRequiredPhase → {}", memberRequiredPhase)
	log.debug("<<< Exiting findAnnotationConstructor()")
    null
} else {
    // The search is done via scope to force Java enhancement. Annotation class might be a 'FirJavaClass'
    fir.unsubstitutedScope(
        useSiteSession = session,
        scopeSession = session.getScopeSession(),
        withForcedTypeCalculator = false,
        memberRequiredPhase = null,
    ).getDeclaredConstructors().singleOrNull()
}

/**
 * Implicit dispatch receiver is present when an extension function declared in object
 * is imported somewhere else and used without directly referencing the object instance
 * itself:
 *
 * ```kt
 * import Foo.bar
 *
 * object Foo { fun String.bar() {} }
 *
 * fun usage() {
 *   "hello".bar() // this call has implicit 'Foo' dispatch receiver
 * }
 * ```
 */
internal val FirResolvedQualifier.isImplicitDispatchReceiver: Boolean
    get() = source?.kind == KtFakeSourceElementKind.ImplicitReceiver

internal fun FirAnnotationContainer.getJvmNameFromAnnotation(session: FirSession, target: AnnotationUseSiteTarget? = null): String? {
	log.debug(">>> Entering getJvmNameFromAnnotation(session={},target={})", session, target)
    val annotationCalls = getAnnotationsByClassId(JvmStandardClassIds.Annotations.JvmName, session)
    return annotationCalls.firstNotNullOfOrNull { call ->
        call.getStringArgument(StandardNames.NAME)
	log.debug("<<< Exiting getJvmNameFromAnnotation(session={},target={})", session, target)
            ?.takeIf { target == null || call.useSiteTarget == target }
    }
}

internal fun FirElement.unwrapSafeCall(): FirElement =
	log.debug(">>> Entering unwrapSafeCall()")
	log.debug("<<< Exiting unwrapSafeCall()")
    (this as? FirSafeCallExpression)?.selector ?: this
