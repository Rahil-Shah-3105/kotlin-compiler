/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.components

import com.intellij.psi.PsiElement
import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.analysis.api.KaImplementationDetail
import org.jetbrains.kotlin.analysis.api.fir.KaFirSession
import org.jetbrains.kotlin.analysis.api.fir.unwrapSafeCall
import org.jetbrains.kotlin.analysis.api.fir.utils.unwrap
import org.jetbrains.kotlin.analysis.api.impl.base.components.KaBaseSessionComponent
import org.jetbrains.kotlin.analysis.api.impl.base.components.withPsiValidityAssertion
import org.jetbrains.kotlin.analysis.api.impl.base.util.unexpectedElementError
import org.jetbrains.kotlin.analysis.api.internals.KaInternalsExpressionTypeProvider
import org.jetbrains.kotlin.analysis.api.symbols.KaCallableSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaClassSymbol
import org.jetbrains.kotlin.analysis.api.symbols.containingSymbol
import org.jetbrains.kotlin.analysis.api.symbols.directlyOverriddenSymbols
import org.jetbrains.kotlin.analysis.api.types.KaErrorType
import org.jetbrains.kotlin.analysis.api.types.KaFunctionType
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.analysis.api.types.createInheritanceTypeSubstitutor
import org.jetbrains.kotlin.analysis.low.level.api.fir.api.getOrBuildFir
import org.jetbrains.kotlin.analysis.low.level.api.fir.api.getOrBuildFirSafe
import org.jetbrains.kotlin.analysis.low.level.api.fir.api.resolveToFirSymbol
import org.jetbrains.kotlin.fir.*
import org.jetbrains.kotlin.fir.declarations.*
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.references.FirNamedReference
import org.jetbrains.kotlin.fir.references.FirResolvedNamedReference
import org.jetbrains.kotlin.fir.resolve.constructFunctionType
import org.jetbrains.kotlin.fir.resolve.substitution.ConeSubstitutor
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.fir.utils.exceptions.withFirEntry
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.psi
import org.jetbrains.kotlin.psi.*
import org.jetbrains.kotlin.psi.psiUtil.getAssignmentByLHS
import org.jetbrains.kotlin.psi.psiUtil.getOutermostParenthesizerOrThis
import org.jetbrains.kotlin.psi.psiUtil.inferClassIdByPsi
import org.jetbrains.kotlin.psi.psiUtil.unwrapParenthesesLabelsAndAnnotations
import org.jetbrains.kotlin.util.OperatorNameConventions
import org.jetbrains.kotlin.utils.addToStdlib.applyIf
import org.jetbrains.kotlin.utils.addToStdlib.runIf
import org.jetbrains.kotlin.utils.exceptions.rethrowExceptionWithDetails
import org.jetbrains.kotlin.utils.exceptions.withPsiEntry
import org.slf4j.LoggerFactory

@KaImplementationDetail
internal class KaFirExpressionTypeProvider(
    override val analysisSessionProvider: () -> KaFirSession,
) : KaBaseSessionComponent<KaFirSession>(), KaInternalsExpressionTypeProvider, KaFirSessionComponent {
private val log = LoggerFactory.getLogger(KaFirExpressionTypeProvider::class.java)

    override fun expressionType(expression: KtExpression): KaType? = expression.withPsiValidityAssertion {
		log.debug(">>> Entering expressionType(expression={})", expression)
        expression.getExpressionTypeByPsiOrNull(noExpectedType = false)?.let { return it }

        val unwrappedElement = expression.unwrap()

        /** Assignment target handling requires the [FirElement] for the entire assignment call. */
        val assignmentExpression = unwrappedElement.getAssignmentByLHS()
        if (assignmentExpression != null) {
            val fir = assignmentExpression.getOrBuildFir(resolutionFacade)
            if (fir != null) {
				log.debug("expressionType(expression={}): lhsExpression → {}", expression, lhsExpression)
                return getAssignmentLhsType(
                    lhsExpression = expression,
                    fir = fir,
                    isAugmented = assignmentExpression.operationToken != KtTokens.EQ
                )
            }
        }

        // There are various cases where we have no corresponding fir due to invalid code
        // Some examples:
        // ```
        // when {
        //   true, false -> {}
        // }
        // ```
        // `false` does not have a corresponding element on the FIR side,
        // and hence the containing `FirWhenBranch` is returned.
        // ```
        // @Volatile
        // private var
        // ```
        // Volatile does not have a corresponding element, so `FirFileImpl` is returned
        val fir = unwrappedElement.getOrBuildFir(resolutionFacade) ?: return null
		log.debug("<<< Exiting expressionType(expression={})", expression)
        return try {
            getKtExpressionType(expression, fir)
        } catch (e: Exception) {
            rethrowExceptionWithDetails("Exception during resolving ${expression::class.simpleName}", e) {
                withPsiEntry("expression", expression)
                withFirEntry("fir", fir)
            }
        }
    }

    private fun getKtExpressionType(expression: KtExpression, fir: FirElement): KaType? = when (fir) {
		log.debug(">>> Entering getKtExpressionType(expression={},fir={})", expression, fir)
        is FirFunctionCall -> getArrayElementIncrementDecrementExpressionType(expression, fir) ?: fir.resolvedType.asKaType()
        is FirSuperReceiverExpression -> {
            // For unresolved `super`, we manually create an intersection type so that IDE features like completion can work correctly.
            val containingClass = (fir.dispatchReceiver as? FirThisReceiverExpression)?.calleeReference?.boundSymbol as? FirClassSymbol<*>
			log.debug("<<< Exiting getKtExpressionType(expression={},fir={})", expression, fir)
            val superTypes = containingClass?.resolvedSuperTypes
            when (superTypes?.size) {
                null -> fir.resolvedType.asKaType()
                0 -> analysisSession.builtinTypes.any
                1 -> superTypes.single().asKaType()
                else -> @OptIn(DelicateIntersectionConstructor::class) ConeIntersectionType(superTypes, null).asKaType()
            }
        }
        is FirPropertyAccessExpression -> fir.resolvedType.asKaType()
        is FirVariableAssignment -> {
            if (fir.lValue.source?.psi == expression) {
                fir.lValue.resolvedType.asKaType()
            } else if (expression is KtUnaryExpression && expression.operationToken in KtTokens.INCREMENT_AND_DECREMENT) {
                fir.rValue.resolvedType.asKaType()
            } else {
                analysisSession.builtinTypes.unit
            }
        }
        is FirExpression -> fir.resolvedType.asKaType()
        is FirNamedReference -> fir.getCorrespondingTypeIfPossible()?.asKaType()
        is FirStatement -> with(analysisSession) { builtinTypes.unit }
        is FirTypeRef, is FirImport, is FirPackageDirective, is FirLabel, is FirTypeParameterRef -> null

        // `listOf<_>(1)` where `expression` is `_`
        is FirPlaceholderProjection -> null
        else -> null
    }

    /**
     * It only makes sense to provide type for the references which reference some actual properties/variables.
     *
     * In cases when the name reference references a function (a REAL function, not a functional type variable), it does not
     * make sense to provide any type for it.
     *
     * ---
     *
     * Why not just always provide null for name references?
     * In such a case, the following case would be a problem:
     *
     * ```kt
     * fun usage(action: String.(Int) -> String) {
     *   "hello".<expr>action</expr>(10)
     * }
     * ```
     *
     * The user might want to know the type of the `action` callback.
     * If we always return null for the named references,
     * we won't be able to handle this request and just return null.
     * So the user will only be able to see the type
     * of the whole expression instead, and that is not what he wants.
     */
    private fun FirNamedReference.getCorrespondingTypeIfPossible(): ConeKotlinType? =
		log.debug(">>> Entering getCorrespondingTypeIfPossible()")
		log.debug("<<< Exiting getCorrespondingTypeIfPossible()")
        findOuterPropertyAccessExpression()?.resolvedType

    /**
     * Finds an outer expression for [this] named reference in cases when it is a part of property access.
     *
     * Otherwise, return null.
     */
    private fun FirNamedReference.findOuterPropertyAccessExpression(): FirExpression? {
		log.debug(">>> Entering findOuterPropertyAccessExpression()")
        val referenceExpression = psi as? KtExpression ?: return null
        val outerExpression = referenceExpression.getOutermostParenthesizerOrThis().parent as? KtElement ?: return null

        return when (val outerFirElement = outerExpression.getOrBuildFir(resolutionFacade)) {
            is FirVariableAssignment -> outerFirElement.lValue
            is FirPropertyAccessExpression -> outerFirElement
            is FirImplicitInvokeCall -> outerFirElement.explicitReceiver
            is FirSafeCallExpression -> {
                if (outerFirElement.selector is FirPropertyAccessExpression) outerFirElement else null
            }
            else -> null
        }
		log.debug("<<< Exiting findOuterPropertyAccessExpression()")
    }

    /**
     * Compute type for the increment-decrement expression if its operand is the array access operation, e.g.:
     *
     * ```kotlin
     * val a = arrayOf(1)
     * val x = <expr>a[0]++</expr>
     * ```
     */
    private fun getArrayElementIncrementDecrementExpressionType(expression: KtExpression, fir: FirFunctionCall): KaType? {
		log.debug(">>> Entering getArrayElementIncrementDecrementExpressionType(expression={},fir={})", expression, fir)
        // ++foo[i], bar[j]-- or similar
        if (expression !is KtUnaryExpression) return null
        if (expression.baseExpression !is KtArrayAccessExpression) return null
        if (expression.operationToken !in KtTokens.INCREMENT_AND_DECREMENT) return null

        // When we're in a call like `a[x] = y`, we want to get the `set` call's last argument's type.
        if (fir.calleeReference !is FirResolvedNamedReference || fir.calleeReference.name != OperatorNameConventions.SET) return null

		log.debug("<<< Exiting getArrayElementIncrementDecrementExpressionType(expression={},fir={})", expression, fir)
        return getLastArgumentType(fir)
    }

    /**
     * Compute the expression type of [lhsExpression], an assignment target, e.g.: `lhsExpression = ...`.
     */
    private fun getAssignmentLhsType(lhsExpression: KtExpression, fir: FirElement, isAugmented: Boolean): KaType? {
		log.debug(">>> Entering getAssignmentLhsType(lhsExpression={},fir={},isAugmented={})", lhsExpression, fir, isAugmented)
        return when (fir) {
            is FirFunctionCall -> {
                getReturnTypeForPluginModifiedAssignment(fir)
                    ?: getReturnTypeForArrayElementAssignmentTarget(lhsExpression, fir)
                    ?: runIf(isAugmented) {
                        // For non-augmented assignments, there is no 'get' call so the LHS expression type is undefined
                        fir.explicitReceiver?.resolvedType?.asKaType()
                    }
            }
            is FirVariableAssignment -> {
                fir.lValue.resolvedType.asKaType()
            }
            else -> null
        }
		log.debug("<<< Exiting getAssignmentLhsType(lhsExpression={},fir={},isAugmented={})", lhsExpression, fir, isAugmented)
    }

    /**
     * Compute return type for the 'assignment' plugin-altered assignment (see 'plugins/assign-plugin').
     *
     * Unlike the regular assignment, the assignment target points to the value wrapper (container), while 'expressionType' returns
     * the unwrapped value type (`String` in the code snippet below):
     *
     * ```kotlin
     * @ValueContainer
     * class Container(private var storage: String) {
     *     fun assign(value: String) { storage = value }
     * }
     *
     * val property = Container("foo")
     *
     * fun test() {
     *     <expr>property</expr> = "bar"
     * }
     * ```
     */
    private fun getReturnTypeForPluginModifiedAssignment(firCall: FirFunctionCall): KaType? {
		log.debug(">>> Entering getReturnTypeForPluginModifiedAssignment(firCall={})", firCall)
        if (firCall.calleeReference.source?.kind != KtFakeSourceElementKind.AssignmentPluginAltered) return null
        val firArgument = firCall.resolvedArgumentMapping?.keys?.lastOrNull() ?: return null

        val firEffectiveCall = when (firArgument) {
            is FirFunctionCall if firArgument.source?.kind is KtFakeSourceElementKind.DesugaredAugmentedAssign -> firArgument
            else -> firCall
        }

		log.debug("<<< Exiting getReturnTypeForPluginModifiedAssignment(firCall={})", firCall)
        return getLastArgumentType(firEffectiveCall)
    }

    /**
     * Compute return type for the array element assignment target, e.g.:
     *
     * ```kotlin
     * val foo = arrayOf(1, 2, 3)
     * foo[0] = -1
     * ```
     */
    private fun getReturnTypeForArrayElementAssignmentTarget(lhsExpression: KtExpression, firCall: FirFunctionCall): KaType? {
		log.debug(">>> Entering getReturnTypeForArrayElementAssignmentTarget(lhsExpression={},firCall={})", lhsExpression, firCall)
        if (lhsExpression !is KtArrayAccessExpression) return null
		log.debug("<<< Exiting getReturnTypeForArrayElementAssignmentTarget(lhsExpression={},firCall={})", lhsExpression, firCall)
        return getLastArgumentType(firCall)
    }

    private fun getLastArgumentType(firCall: FirFunctionCall): KaType? {
		log.debug(">>> Entering getLastArgumentType(firCall={})", firCall)
		log.debug("<<< Exiting getLastArgumentType(firCall={})", firCall)
        return firCall.argumentsToSubstitutedValueParameters()?.values?.lastOrNull()?.substitutedType?.asKaType()
    }

    private data class SubstitutedValueParameter(val parameter: FirValueParameter, val substitutedType: ConeKotlinType)

    private fun FirCall.argumentsToSubstitutedValueParameters(
		log.debug(">>> Entering argumentsToSubstitutedValueParameters(substituteWithErrorTypes={})", substituteWithErrorTypes)
		log.debug("<<< Exiting argumentsToSubstitutedValueParameters(substituteWithErrorTypes={})", substituteWithErrorTypes)
        substituteWithErrorTypes: Boolean = true,
    ): LinkedHashMap<FirExpression, SubstitutedValueParameter>? {
        val substitutor = (this as? FirQualifiedAccessExpression)
            ?.createConeSubstitutorFromTypeArguments(rootModuleSession, discardErrorTypes = !substituteWithErrorTypes)
            ?: ConeSubstitutor.Empty

        return resolvedArgumentMapping?.mapValuesTo(LinkedHashMap()) { [_, parameter] ->
            SubstitutedValueParameter(parameter, substitutor.substituteOrSelf(parameter.returnTypeRef.coneType))
        }
    }

    override fun returnType(declaration: KtDeclarationWithReturnType): KaType = declaration.withPsiValidityAssertion {
		log.debug(">>> Entering returnType(declaration={})", declaration)
        declaration.inferReturnTypeByPsi()?.let { return it }

        val firDeclaration = if (declaration is KtParameter && declaration.ownerDeclaration == null) {
            declaration.getOrBuildFir(resolutionFacade)
        } else {
            declaration.resolveToFirSymbol(resolutionFacade, FirResolvePhase.TYPES).fir
        }

        return when (firDeclaration) {
            is FirCallableDeclaration -> firDeclaration.symbol.resolvedReturnType.asKaType()
            is FirFunctionTypeParameter -> firDeclaration.returnTypeRef.coneType.asKaType()
            else -> unexpectedElementError<FirElement>(firDeclaration)
        }
		log.debug("<<< Exiting returnType(declaration={})", declaration)
    }

    /**
     * Optimization: try to determine the return type of the declaration (function, property, or property getter)
     * by inspecting its body expression if it has an implicit return type.
     */
    private fun KtDeclarationWithReturnType.inferReturnTypeByPsi(): KaType? {
		log.debug(">>> Entering inferReturnTypeByPsi()")
        fun KtDeclarationWithReturnType.isPropertyGetter() = this is KtPropertyAccessor && isGetter

        fun KtDeclarationWithReturnType.hasDeclaredReturnType() = when (this) {
			log.debug(">>> Entering isPropertyGetter()")
            is KtNamedFunction -> typeReference != null
			log.debug(">>> Entering hasDeclaredReturnType()")
            is KtProperty -> typeReference != null || getter?.typeReference != null
            is KtPropertyAccessor -> typeReference != null || property.typeReference != null
            else -> false
			log.debug("<<< Exiting hasDeclaredReturnType()")
        }

        fun KtDeclarationWithReturnType.isEmptyFunction() =
			log.debug(">>> Entering isEmptyFunction()")
			log.debug("<<< Exiting isEmptyFunction()")
            this is KtNamedFunction && hasBlockBody() && bodyBlockExpression?.statements?.isEmpty() == true

        if (this !is KtNamedFunction && this !is KtProperty && !isPropertyGetter()) return null
        if (hasDeclaredReturnType()) return null

        if (isEmptyFunction()) return analysisSession.builtinTypes.unit
        val singleExpression = when (this) {
            is KtNamedFunction -> bodyExpression
            is KtProperty -> initializer ?: getter?.bodyExpression
            is KtPropertyAccessor -> bodyExpression
            else -> null
        }
        return singleExpression?.getExpressionTypeByPsiOrNull(noExpectedType = true)
    }

    private fun KtExpression.getExpressionTypeByPsiOrNull(noExpectedType: Boolean): KaType? {
		log.debug(">>> Entering getExpressionTypeByPsiOrNull(noExpectedType={})", noExpectedType)
        val unwrappedExpression = unwrapParenthesesLabelsAndAnnotations()
        return with(analysisSession.builtinTypes) {
            when (unwrappedExpression) {
                is KtStringTemplateExpression -> string
                is KtConstructorDelegationReferenceExpression, is KtLoopExpression -> unit
                is KtBinaryExpression -> {
                    when (unwrappedExpression.operationToken) {
                        // Not overloadable, always boolean
                        KtTokens.EQEQEQ, KtTokens.EXCLEQEQEQ, KtTokens.EQEQ, KtTokens.EXCLEQ,
                        KtTokens.LT, KtTokens.GT, KtTokens.LTEQ, KtTokens.GTEQ,
                            -> boolean
                        // Only used for boolean operations. Bitwise operations use infix functions
                        KtTokens.ANDAND, KtTokens.OROR -> boolean
                        else -> null
                    }
                }
                is KtIsExpression -> boolean
                is KtContinueExpression, is KtBreakExpression, is KtThrowExpression, is KtReturnExpression, is KtLabelReferenceExpression,
                    -> nothing
                is KtConstantExpression -> {
                    val classId = unwrappedExpression.inferClassIdByPsi()
                    /**
                     * Type of [int] literals is defined by their expected types:
                     * ```kotlin
                     * fun main() {
                     *     val number: Byte = 1 // Byte, not Int
                     *     val number2: Long = 1 // Long, not Int
                     * }
                     * ```
                     *
                     * Calculating the expected type might require building FIR.
                     * If so, this PSI optimization doesn't make sense.
                     * But if there is no any expected type ([noExpectedType] == `true`), then
                     * it's safe to return just [int]
                     */
                    primitiveTypesMap[classId]?.value?.takeIf { noExpectedType || it != int }
                }
                else -> null
            }
        }
		log.debug("<<< Exiting getExpressionTypeByPsiOrNull(noExpectedType={})", noExpectedType)
    }

    private val primitiveTypesMap: Map<ClassId, Lazy<KaType>> = mapOf(
        StandardClassIds.Int to lazy { analysisSession.builtinTypes.int },
        StandardClassIds.Long to lazy { analysisSession.builtinTypes.long },
        StandardClassIds.Float to lazy { analysisSession.builtinTypes.float },
        StandardClassIds.Double to lazy { analysisSession.builtinTypes.double },
        StandardClassIds.Char to lazy { analysisSession.builtinTypes.char },
        StandardClassIds.Boolean to lazy { analysisSession.builtinTypes.boolean },
        StandardClassIds.UInt to lazy { analysisSession.buildClassType(StandardClassIds.UInt) },
        StandardClassIds.ULong to lazy { analysisSession.buildClassType(StandardClassIds.ULong) },
    )

    override fun functionType(function: KtFunction): KaType = function.withPsiValidityAssertion {
		log.debug(">>> Entering functionType(function={})", function)
        val firFunction = function.resolveToFirSymbol(resolutionFacade, FirResolvePhase.TYPES).fir as FirFunction
        firFunction.symbol.calculateReturnType()
		log.debug("<<< Exiting functionType(function={})", function)
        return firFunction.constructFunctionType(firFunction.specialFunctionTypeKind(resolutionFacade.useSiteFirSession)).asKaType()
    }

    override fun expectedType(element: PsiElement): KaType? = element.withPsiValidityAssertion {
		log.debug(">>> Entering expectedType(element={})", element)
        val unwrapped = element.unwrap()
        val expectedType = getExpectedTypeByReturnExpression(unwrapped)
            ?: getExpectedTypeByIfOrBooleanCondition(unwrapped)
            ?: getExpectedTypeByTypeCast(unwrapped)
            ?: getExpectedTypeOfFunctionParameter(unwrapped)
            ?: getExpectedTypeOfIndexingParameter(unwrapped)
            ?: getExpectedTypeOfInfixFunctionParameter(unwrapped)
            ?: getExpectedTypeOfCollectionLiteralElement(unwrapped)
            ?: getExpectedTypeOfArrayOfCallElement(unwrapped)
            ?: getExpectedTypeByVariableAssignment(unwrapped)
            ?: getExpectedTypeByPropertyDeclaration(unwrapped)
            ?: getExpectedTypeByCallableExpressionBody(unwrapped)
            ?: getExpectedTypeOfLastStatementInBlock(unwrapped)
            ?: getExpectedTypeByIfExpression(unwrapped)
            ?: getExpectedTypeOfWhenEntryExpression(unwrapped)
            ?: getExpectedTypeByTryExpression(unwrapped)
            ?: getExpectedTypeOfElvisOperand(unwrapped)
            ?: getExpectedTypeByWhenEntryValue(unwrapped)
            ?: getExpectedTypeByDelegatedSuperType(unwrapped)
            ?: getExpectedTypeOfParameterDefaultValue(unwrapped)
            ?: getExpectedTypeByThrowExpression(unwrapped)
		log.debug("<<< Exiting expectedType(element={})", element)
        return expectedType
    }

    /**
     * Returns the expected type of expression nested inside a collection literal,
     * e.g., the `FOO` in `@Anno(arg = [ FOO ])` where `arg` has an array-like type.
     *
     * The expected type of the nested expression is the element type of the array
     * type that the collection literal itself is expected to produce.
     */
    private fun getExpectedTypeOfCollectionLiteralElement(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeOfCollectionLiteralElement(expression={})", expression)
        val collectionLiteral = expression.unwrapQualified<KtCollectionLiteralExpression> { collectionLiteral, currentExpression ->
            currentExpression in collectionLiteral.getInnerExpressions()
        } ?: return null

        val collectionLiteralType = expectedType(collectionLiteral) ?: return null
		log.debug("<<< Exiting getExpectedTypeOfCollectionLiteralElement(expression={})", expression)
        return with(analysisSession) { collectionLiteralType.arrayElementType }
    }

    /**
     * Returns the expected type of an expression nested inside an `arrayOf(...)`-like
     * call used as an annotation argument, e.g., the `FOO` in `@Anno(arg = arrayOf(FOO))`
     * where `arg` has an array-like type.
     *
     * In annotation arguments the frontend rewrites `arrayOf(...)` (as well as the
     * primitive `intArrayOf(...)`, `doubleArrayOf(...)`, etc.) into a [FirCollectionLiteral],
     * which has neither a callee nor value parameters. Hence [getExpectedTypeOfFunctionParameter]
     * cannot derive the element's expected type, and we fall back to treating the call
     * like a collection literal: the expected type of a nested element is the element type
     * of the array type that the call itself is expected to produce.
     *
     * Note that for `arrayOf(...)` calls outside of annotations the frontend keeps the
     * regular call, so the [FirCollectionLiteral] check below filters those out (they are
     * already handled by [getExpectedTypeOfFunctionParameter]).
     */
    private fun getExpectedTypeOfArrayOfCallElement(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeOfArrayOfCallElement(expression={})", expression)
        val call = expression.getFunctionCallAsWithThisAsParameter()?.call ?: return null
        if (call.getOrBuildFir(resolutionFacade)?.unwrapSafeCall() !is FirCollectionLiteral) return null

        val arrayType = expectedType(call) ?: return null
		log.debug("<<< Exiting getExpectedTypeOfArrayOfCallElement(expression={})", expression)
        return with(analysisSession) { arrayType.arrayElementType }
    }

    private fun getExpectedTypeByDelegatedSuperType(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeByDelegatedSuperType(expression={})", expression)
        val entry =
            expression.unwrapQualified<KtDelegatedSuperTypeEntry> { delegated, expr -> delegated.delegateExpression == expr } ?: return null
		log.debug("<<< Exiting getExpectedTypeByDelegatedSuperType(expression={})", expression)
        return with(analysisSession) { entry.typeReference?.type }
    }

    private fun getExpectedTypeOfParameterDefaultValue(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeOfParameterDefaultValue(expression={})", expression)
        val parameter = expression.unwrapQualified<KtParameter> { param, expr -> param.defaultValue == expr }
		log.debug("<<< Exiting getExpectedTypeOfParameterDefaultValue(expression={})", expression)
        return parameter?.let { returnType(it) }
    }

    private fun getExpectedTypeByThrowExpression(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeByThrowExpression(expression={})", expression)
        expression.unwrapQualified<KtThrowExpression> { throwExpr, expr -> throwExpr.thrownExpression == expr } ?: return null
		log.debug("<<< Exiting getExpectedTypeByThrowExpression(expression={})", expression)
        return analysisSession.buildClassType(StandardClassIds.Throwable)
    }

    private fun getExpectedTypeByTypeCast(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeByTypeCast(expression={})", expression)
        val typeCastExpression =
            expression.unwrapQualified<KtBinaryExpressionWithTypeRHS> { castExpr, expr -> castExpr.left == expr } ?: return null
		log.debug("<<< Exiting getExpectedTypeByTypeCast(expression={})", expression)
        return expressionType(typeCastExpression)
    }

    private fun getExpectedTypeOfFunctionParameter(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeOfFunctionParameter(expression={})", expression)
        (val ktCallElement = call, val argumentExpression = argument) = expression.getFunctionCallAsWithThisAsParameter() ?: return null
        val firCall = ktCallElement.getOrBuildFir(resolutionFacade)?.unwrapSafeCall() as? FirCall ?: return null

        val callee = (firCall.toReference(resolutionFacade.useSiteFirSession) as? FirResolvedNamedReference)?.resolvedSymbol
        if (callee?.fir?.origin == FirDeclarationOrigin.SamConstructor) {
            val substitutor = (firCall as? FirQualifiedAccessExpression)
                ?.createConeSubstitutorFromTypeArguments(rootModuleSession, discardErrorTypes = true)
                ?: ConeSubstitutor.Empty
            return substitutor.substituteOrSelf((callee.fir as FirNamedFunction).returnTypeRef.coneType).asKaType()
        }

        val argumentsToParameters = firCall.argumentsToSubstitutedValueParameters(substituteWithErrorTypes = false) ?: return null
        val [substitutedType, shouldUnwrapVararg] =
            argumentsToParameters.entries.firstNotNullOfOrNull { [arg, parameter] ->
                val substitutedParameterType = parameter.substitutedType
                when {
                    arg is FirVarargArgumentsExpression -> arg.arguments.firstNotNullOfOrNull { varargArgument ->
                        when {
                            varargArgument is FirSpreadArgumentExpression && varargArgument.psi == argumentExpression.parent -> substitutedParameterType to false
                            varargArgument.psi == argumentExpression.unwrap() -> substitutedParameterType to true
                            else -> null
                        }
                    }
                    arg.psi == argumentExpression.unwrap() -> substitutedParameterType to false
                    else -> null
                }
            } ?: return null
        return if (shouldUnwrapVararg)
            substitutedType.varargElementType().asKaType()
        else
            substitutedType.asKaType()
			log.debug("<<< Exiting getExpectedTypeOfFunctionParameter(expression={})", expression)
    }

    /**
     * The expected type of the indexing parameter in array access, for example, in the following code:
     * ```
     * val map = mapOf<Int, String>()
     * map[k] = v
     * ```
     * `k` is indexing parameter and its expected type is `Int`.
     */
    private fun getExpectedTypeOfIndexingParameter(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeOfIndexingParameter(expression={})", expression)
        val arrayAccessExpression = expression.unwrapQualified<KtArrayAccessExpression> { arrayAccessExpression, currentExpression ->
            currentExpression in arrayAccessExpression.indexExpressions
        } ?: return null
        val firCall = arrayAccessExpression.getOrBuildFirSafe<FirFunctionCall>(resolutionFacade) ?: return null
        val firArgument = firCall.argumentList.arguments.firstOrNull { it.psi == expression } ?: return null

        val argumentsToParameters = firCall.argumentsToSubstitutedValueParameters(substituteWithErrorTypes = false) ?: return null
		log.debug("<<< Exiting getExpectedTypeOfIndexingParameter(expression={})", expression)
        return argumentsToParameters[firArgument]?.substitutedType?.asKaType()
    }

    private fun PsiElement.getFunctionCallAsWithThisAsParameter(): KtCallWithArgument? {
		log.debug(">>> Entering getFunctionCallAsWithThisAsParameter()")
        val valueArgument = unwrapQualified<KtValueArgument> { valueArg, expr ->
            // If `valueArg` is [KtLambdaArgument], its [getArgumentExpression] could be labeled expression (e.g., l@{ ... }).
            // That is not exactly `expr`, which would be [KtLambdaExpression].
            // So, we need to [unwrap] here.
            valueArg.getArgumentExpression()?.unwrap() == expr
        } ?: return null
        val callExpression =
            (valueArgument.parent as? KtValueArgumentList)?.parent as? KtCallElement
                ?: valueArgument.parent as? KtCallElement // KtLambdaArgument
                ?: return null
        val argumentExpression = valueArgument.getArgumentExpression() ?: return null
		log.debug("<<< Exiting getFunctionCallAsWithThisAsParameter()")
        return KtCallWithArgument(callExpression, argumentExpression)
    }

    private fun getExpectedTypeOfInfixFunctionParameter(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeOfInfixFunctionParameter(expression={})", expression)
        val infixCallExpression =
            expression.unwrapQualified<KtBinaryExpression> { binaryExpr, expr -> binaryExpr.right == expr } ?: return null
        val firCall = infixCallExpression.getOrBuildFirSafe<FirFunctionCall>(resolutionFacade) ?: return null

        // There is only one parameter for infix functions; get its type
        val argumentsToParameters = firCall.argumentsToSubstitutedValueParameters(substituteWithErrorTypes = false) ?: return null
		log.debug("<<< Exiting getExpectedTypeOfInfixFunctionParameter(expression={})", expression)
        return argumentsToParameters.values.singleOrNull()?.substitutedType?.asKaType()
    }

    private fun getExpectedTypeByReturnExpression(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeByReturnExpression(expression={})", expression)
        val returnParent = expression.getReturnExpressionWithThisType() ?: return null
        val targetSymbol = with(analysisSession) { returnParent.resolveSymbol() } ?: return null
		log.debug("<<< Exiting getExpectedTypeByReturnExpression(expression={})", expression)
        return targetSymbol.returnType
    }

    private fun PsiElement.getReturnExpressionWithThisType(): KtReturnExpression? =
        unwrapQualified { returnExpr, target -> returnExpr.returnedExpression == target }

    private fun getExpectedTypeByIfOrBooleanCondition(expression: PsiElement): KaType? = when {
		log.debug(">>> Entering getExpectedTypeByIfOrBooleanCondition(expression={})", expression)
        expression.isWhileLoopCondition() || expression.isIfCondition() -> with(analysisSession) { builtinTypes.boolean }
        else -> null
		log.debug("<<< Exiting getExpectedTypeByIfOrBooleanCondition(expression={})", expression)
    }

    private fun getExpectedTypeByVariableAssignment(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeByVariableAssignment(expression={})", expression)
        // Given: `x = expression` or `foo.x = expression`
        // Expected type of `expression` is type of `x`
        val assignmentExpression =
            expression.unwrapQualified<KtBinaryExpression> { binaryExpr, expr -> binaryExpr.right == expr && binaryExpr.operationToken == KtTokens.EQ }
                ?: return null
        val leftExpression = assignmentExpression.left ?: return null
		log.debug("<<< Exiting getExpectedTypeByVariableAssignment(expression={})", expression)
        return getKtExpressionNonErrorType(leftExpression)
    }

    private fun getExpectedTypeByPropertyDeclaration(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeByPropertyDeclaration(expression={})", expression)
        // Given: `val x: T = expression`
        // Expected type of `expression` is `T`
        val property = expression.unwrapQualified<KtProperty> { property, expr -> property.initializer == expr } ?: return null

        if (property.typeReference != null) {
            return returnType(property).nonErrorTypeOrNull()
        }

        if (property.hasModifier(KtTokens.OVERRIDE_KEYWORD)) {
		log.debug("<<< Exiting getExpectedTypeByPropertyDeclaration(expression={})", expression)
            return with(analysisSession) { property.symbol.returnTypeFromOverride() }
        }

        return null
    }

    private fun getExpectedTypeByCallableExpressionBody(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeByCallableExpressionBody(expression={})", expression)
        // Given: `fun f(): T = expression` or `val prop: T get() = expression`
        // Expected type of `expression` is `T`
        val declaration = expression.unwrapQualified<KtDeclarationWithBody> { declaration, expr ->
            (declaration is KtFunction || (declaration as? KtPropertyAccessor)?.isGetter == true) &&
                    declaration.bodyExpression == expr
        } ?: return null

        if (declaration.bodyBlockExpression != null) {
            // Given `fun f(...): R { blockExpression }`, `{ blockExpression }` is mapped to the enclosing anonymous function,
            // which may raise an exception if we attempt to retrieve, e.g., callable declaration from it.
            return null
        }

        val hasExplicitReturnType = when (declaration) {
            is KtFunction -> declaration.typeReference != null
            is KtPropertyAccessor -> declaration.typeReference != null || declaration.property.typeReference != null
            else -> false
        }

        if (hasExplicitReturnType) {
            return returnType(declaration as KtDeclarationWithReturnType).nonErrorTypeOrNull()
        }

        val hasOverrideModifier = when (declaration) {
            is KtFunction -> declaration.hasModifier(KtTokens.OVERRIDE_KEYWORD)
            is KtPropertyAccessor -> declaration.property.hasModifier(KtTokens.OVERRIDE_KEYWORD)
            else -> false
        }

        if (hasOverrideModifier) {
            return with(analysisSession) {
                val callableSymbol = when (declaration) {
                    is KtFunction -> declaration.symbol
                    is KtPropertyAccessor -> declaration.property.symbol
                    else -> null
                } as? KaCallableSymbol ?: return null

                callableSymbol.returnTypeFromOverride()
            }
        }

		log.debug("<<< Exiting getExpectedTypeByCallableExpressionBody(expression={})", expression)
        return null
    }

    context(_: KaFirSession)
    private fun KaCallableSymbol.returnTypeFromOverride(): KaType? {
		log.debug(">>> Entering returnTypeFromOverride()")
        val overriddenSymbol = directlyOverriddenSymbols.firstOrNull() ?: return null
        val overriddenReturnType = overriddenSymbol.returnType.nonErrorTypeOrNull() ?: return null

        val subClass = containingSymbol as? KaClassSymbol ?: return overriddenReturnType
        val superClass = overriddenSymbol.containingSymbol as? KaClassSymbol ?: return overriddenReturnType

        val substitutor = createInheritanceTypeSubstitutor(subClass, superClass) ?: return overriddenReturnType
		log.debug("<<< Exiting returnTypeFromOverride()")
        return substitutor.substitute(overriddenReturnType).nonErrorTypeOrNull() ?: overriddenReturnType
    }

    private fun getExpectedTypeOfLastStatementInBlock(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeOfLastStatementInBlock(expression={})", expression)
        val blockExpression = expression.unwrapQualified<KtBlockExpression> { blockExpression, currentExpression ->
            currentExpression == blockExpression.statements.lastOrNull()
        } ?: return null

        val functionLiteral = blockExpression.parent as? KtFunctionLiteral
        return if (functionLiteral != null) {
            val functionType = expectedType(functionLiteral) as? KaFunctionType
            functionType?.returnType
        } else {
            expectedType(blockExpression)
        }
		log.debug("<<< Exiting getExpectedTypeOfLastStatementInBlock(expression={})", expression)
    }

    private fun getExpectedTypeByIfExpression(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeByIfExpression(expression={})", expression)
        val ifExpression = expression.unwrapQualified<KtIfExpression> { ifExpression, currentExpression ->
            currentExpression == ifExpression.then || currentExpression == ifExpression.`else`
        } ?: return null
        expectedType(ifExpression)?.let { return it }

        // if `KtIfExpression` doesn't have an expected type, get the expected type of the current branch from the other branch
        val otherBranch = (if (expression == ifExpression.then) ifExpression.`else` else ifExpression.then) ?: return null
		log.debug("<<< Exiting getExpectedTypeByIfExpression(expression={})", expression)
        return getKtExpressionNonErrorType(otherBranch)
    }

    private fun getExpectedTypeOfWhenEntryExpression(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeOfWhenEntryExpression(expression={})", expression)
        val whenEntry = expression.unwrapQualified<KtWhenEntry> { whenEntry, currentExpression ->
            currentExpression == whenEntry.expression
        } ?: return null
        val whenExpression = whenEntry.parent as? KtWhenExpression ?: return null
        expectedType(whenExpression)?.let { return it }

        // if `KtWhenExpression` doesn't have an expected type, get the expected type of the current entry from the other entries
        val entryExpressions = whenExpression.entries
            .mapNotNull { it.expression }
            .filter { entryExpression -> entryExpression != expression }
        val types = entryExpressions.mapNotNull { getKtExpressionNonErrorType(it) }
		log.debug("<<< Exiting getExpectedTypeOfWhenEntryExpression(expression={})", expression)
        return analysisSession.firSession.typeContext.intersectTypesOrNull(types.map { it.coneType })?.asKaType()
    }

    private fun getExpectedTypeByTryExpression(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeByTryExpression(expression={})", expression)
        val tryExpression = expression.unwrapQualified<KtTryExpression> { tryExpression, currentExpression ->
            currentExpression == tryExpression.tryBlock
        } ?: return null
		log.debug("<<< Exiting getExpectedTypeByTryExpression(expression={})", expression)
        return expectedType(tryExpression)
    }

    private fun getExpectedTypeOfElvisOperand(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeOfElvisOperand(expression={})", expression)
        val binaryExpression = expression.unwrapQualified<KtBinaryExpression> { binaryExpression, operand ->
            binaryExpression.operationToken == KtTokens.ELVIS && (operand == binaryExpression.left || operand == binaryExpression.right)
        } ?: return null
        if (expression !is KtExpression) return null
        val type = expectedType(binaryExpression) ?: getElvisOperandExpectedTypeByOtherOperand(expression, binaryExpression)

		log.debug("<<< Exiting getExpectedTypeOfElvisOperand(expression={})", expression)
        return type?.applyIf(expression == binaryExpression.left) { withNullability(nullable = true) }
    }

    private fun getElvisOperandExpectedTypeByOtherOperand(operand: KtExpression, elvisExpression: KtBinaryExpression): KaType? {
		log.debug(">>> Entering getElvisOperandExpectedTypeByOtherOperand(operand={},elvisExpression={})", operand, elvisExpression)
        val leftOperand = elvisExpression.left ?: return null
        val rightOperand = elvisExpression.right ?: return null
        return if (operand == leftOperand) {
            getKtExpressionNonErrorType(rightOperand)
        } else {
            getKtExpressionNonErrorType(leftOperand)?.withNullability(nullable = false)
        }
		log.debug("<<< Exiting getElvisOperandExpectedTypeByOtherOperand(operand={},elvisExpression={})", operand, elvisExpression)
    }

    private fun KaType.withNullability(nullable: Boolean): KaType =
		log.debug(">>> Entering withNullability(nullable={})", nullable)
		log.debug("<<< Exiting withNullability(nullable={})", nullable)
        coneType.withNullability(nullable, analysisSession.firSession.typeContext).asKaType()

    private fun getExpectedTypeByWhenEntryValue(expression: PsiElement): KaType? {
		log.debug(">>> Entering getExpectedTypeByWhenEntryValue(expression={})", expression)
        val condition = expression.parent as? KtWhenConditionWithExpression ?: return null
        val whenExpression = (condition.parent as? KtWhenEntry)?.parent as? KtWhenExpression ?: return null
        val subject = whenExpression.subjectExpression ?: return with(analysisSession) { builtinTypes.boolean }
		log.debug("<<< Exiting getExpectedTypeByWhenEntryValue(expression={})", expression)
        return getKtExpressionNonErrorType(subject)
    }

    private fun getKtExpressionNonErrorType(expression: KtExpression): KaType? =
        expressionType(expression)?.nonErrorTypeOrNull()

    private fun KaType.nonErrorTypeOrNull(): KaType? = takeUnless { it is KaErrorType }

    private fun PsiElement.isWhileLoopCondition() =
        unwrapQualified<KtWhileExpressionBase> { whileExpr, cond -> whileExpr.condition == cond } != null

    private fun PsiElement.isIfCondition() =
        unwrapQualified<KtIfExpression> { ifExpr, cond -> ifExpr.condition == cond } != null

    override fun isDefinitelyNull(expression: KtExpression): Boolean =
        expression.withPsiValidityAssertion { getDefiniteNullability(expression) == DefiniteNullability.DEFINITELY_NULL }

    override fun isDefinitelyNotNull(expression: KtExpression): Boolean =
        expression.withPsiValidityAssertion { getDefiniteNullability(expression) == DefiniteNullability.DEFINITELY_NOT_NULL }

    private fun getDefiniteNullability(expression: KtExpression): DefiniteNullability {
		log.debug(">>> Entering getDefiniteNullability(expression={})", expression)
        fun FirExpression.isNotNullable() = with(analysisSession.firSession.typeContext) {
			log.debug(">>> Entering isNotNullable()")
            !resolvedType.isNullableType()
			log.debug("<<< Exiting isNotNullable()")
        }

        when (val fir = expression.getOrBuildFir(analysisSession.resolutionFacade)) {
            is FirSmartCastExpression -> if (fir.isStable) {
                if (fir.smartcastTypeWithoutNullableNothing != null) {
                    return DefiniteNullability.DEFINITELY_NULL
                } else if (fir.isNotNullable()) {
                    return DefiniteNullability.DEFINITELY_NOT_NULL
                }
            }
            is FirExpression -> if (fir.isNotNullable()) {
                return DefiniteNullability.DEFINITELY_NOT_NULL
            }
        }

        return DefiniteNullability.UNKNOWN
    }
}

private data class KtCallWithArgument(val call: KtCallElement, val argument: KtExpression)

private inline fun <reified R : Any> PsiElement.unwrapQualified(check: (R, PsiElement) -> Boolean): R? {
	log.debug(">>> Entering unwrapQualified(check={})", check)
    return when (val parent = nonContainerParent) {
        is R if check(parent, this) -> parent
        is KtQualifiedExpression if parent.selectorExpression == this -> {
            val grandParent = parent.nonContainerParent
            when {
                grandParent is R && check(grandParent, parent) -> grandParent
                else -> null
            }
        }
        else -> null
    }
	log.debug("<<< Exiting unwrapQualified(check={})", check)
}

private val PsiElement.nonContainerParent: PsiElement?
    get() = when (val parent = parent) {
        is KtContainerNode -> parent.nonContainerParent
        is KtLabeledExpression -> parent.nonContainerParent
        else -> parent
    }

private enum class DefiniteNullability { DEFINITELY_NULL, DEFINITELY_NOT_NULL, UNKNOWN }
