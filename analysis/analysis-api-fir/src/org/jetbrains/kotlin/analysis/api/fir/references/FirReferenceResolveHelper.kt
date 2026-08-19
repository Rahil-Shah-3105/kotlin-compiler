/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.references

import com.intellij.psi.PsiElement
import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.analysis.api.fir.KaFirSession
import org.jetbrains.kotlin.analysis.api.fir.KaSymbolByFirBuilder
import org.jetbrains.kotlin.analysis.api.fir.buildSymbol
import org.jetbrains.kotlin.analysis.api.fir.unwrapSafeCall
import org.jetbrains.kotlin.analysis.api.impl.base.util.unexpectedElementError
import org.jetbrains.kotlin.analysis.api.symbols.KaPackageSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaSymbol
import org.jetbrains.kotlin.analysis.low.level.api.fir.api.getOrBuildFir
import org.jetbrains.kotlin.analysis.low.level.api.fir.api.throwUnexpectedFirElementError
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.*
import org.jetbrains.kotlin.fir.declarations.builder.buildImport
import org.jetbrains.kotlin.fir.declarations.builder.buildResolvedImport
import org.jetbrains.kotlin.fir.declarations.utils.classId
import org.jetbrains.kotlin.fir.declarations.utils.isCompanion
import org.jetbrains.kotlin.fir.declarations.utils.isStatic
import org.jetbrains.kotlin.fir.expressions.FirCall
import org.jetbrains.kotlin.fir.expressions.FirResolvedQualifier
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMappingIncludingContextArguments
import org.jetbrains.kotlin.fir.psi
import org.jetbrains.kotlin.fir.references.FirReference
import org.jetbrains.kotlin.fir.references.FirResolvedNamedReference
import org.jetbrains.kotlin.fir.resolve.ScopeSession
import org.jetbrains.kotlin.fir.resolve.diagnostics.ConeUnmatchedTypeArgumentsError
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.resolve.toSymbol
import org.jetbrains.kotlin.fir.scopes.impl.FirExplicitSimpleImportingScope
import org.jetbrains.kotlin.fir.scopes.processClassifiersByName
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassifierSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.psi
import org.jetbrains.kotlin.psi.*
import org.jetbrains.kotlin.psi.psiUtil.*
import org.jetbrains.kotlin.resolve.ROOT_PREFIX_FOR_IDE_RESOLUTION_MODE
import org.jetbrains.kotlin.utils.addIfNotNull
import org.jetbrains.kotlin.utils.addToStdlib.ifNotEmpty
import org.slf4j.LoggerFactory

internal object FirReferenceResolveHelper {
	private val log = LoggerFactory.getLogger(FirReferenceResolveHelper::class.java)
    fun FirResolvedTypeRef.toTargetSymbol(session: FirSession, symbolBuilder: KaSymbolByFirBuilder): KaSymbol? {
		log.debug(">>> Entering toTargetSymbol(session={},symbolBuilder={})", session, symbolBuilder)
        // When you call a method from Java with type arguments, in FIR they are currently represented as flexible types.
        // TODO Consider handling other non-ConeLookupTagBasedType types here (see KT-66418)
        val type = getDeclaredType()?.lowerBoundIfFlexible() as? ConeLookupTagBasedType

        return type?.toTargetSymbol(session, symbolBuilder) ?: run {
            val diagnostic = (this as? FirErrorTypeRef)?.diagnostic
            (diagnostic as? ConeUnmatchedTypeArgumentsError)?.symbol?.fir?.buildSymbol(symbolBuilder)
        }
		log.debug("<<< Exiting toTargetSymbol(session={},symbolBuilder={})", session, symbolBuilder)
    }

    private fun ConeKotlinType.toTargetSymbol(session: FirSession, symbolBuilder: KaSymbolByFirBuilder): KaSymbol? {
        val type = abbreviatedTypeOrSelf as? ConeLookupTagBasedType
        val resolvedSymbol = type?.lookupTag?.toSymbol(session) as? FirBasedSymbol<*>

        val symbol = resolvedSymbol ?: run {
            val diagnostic = (this as? ConeErrorType)?.diagnostic
            (diagnostic as? ConeUnmatchedTypeArgumentsError)?.symbol
        }

        return symbol?.fir?.buildSymbol(symbolBuilder)
    }

    private fun FirResolvedTypeRef.getDeclaredType() =
        if (this.delegatedTypeRef?.source?.kind == KtFakeSourceElementKind.ArrayTypeFromVarargParameter) coneType.arrayElementType()
        else coneType

    private fun ClassId.toTargetPsi(
        session: FirSession,
        symbolBuilder: KaSymbolByFirBuilder,
		log.debug(">>> Entering toTargetPsi(session={},symbolBuilder={},calleeReference={})", session, symbolBuilder, calleeReference)
		log.debug("<<< Exiting toTargetPsi(session={},symbolBuilder={},calleeReference={})", session, symbolBuilder, calleeReference)
        calleeReference: FirReference? = null,
    ): KaSymbol? {
        val classLikeDeclaration = this.toSymbol(session)?.fir
        if (classLikeDeclaration is FirRegularClass) {
            if (calleeReference is FirResolvedNamedReference) {
                val callee = calleeReference.resolvedSymbol.fir as? FirCallableDeclaration
                // TODO: check callee owner directly?
                if (callee !is FirConstructor && callee?.isStatic != true) {
                    classLikeDeclaration.companionObjectSymbol?.let { return it.fir.buildSymbol(symbolBuilder) }
                }
            }
        }
        return classLikeDeclaration?.buildSymbol(symbolBuilder)
    }

    private fun getPackageSymbolFor(
        expression: KtSimpleNameExpression,
        symbolBuilder: KaSymbolByFirBuilder,
    ): KaPackageSymbol? {
		log.debug(">>> Entering getPackageSymbolFor(expression={},symbolBuilder={})", expression, symbolBuilder)
		log.debug("<<< Exiting getPackageSymbolFor(expression={},symbolBuilder={})", expression, symbolBuilder)
        return symbolBuilder.createPackageSymbolIfOneExists(getQualifierSelected(expression, forQualifiedType = true))
    }

    fun getQualifierSelected(expression: KtSimpleNameExpression, forQualifiedType: Boolean): FqName {
		log.debug(">>> Entering getQualifierSelected(expression={},forQualifiedType={})", expression, forQualifiedType)
        val qualified = when {
            forQualifiedType -> expression.parent?.takeIf { it is KtUserType && it.referenceExpression === expression }
            else -> expression.getQualifiedExpressionForSelector()
        }

        return when (qualified) {
            null -> FqName(expression.getReferencedName())
            else -> {
                val refs =
                    if (qualified is KtUserType && qualified.stub != null && (qualified.containingFile as? KtFile)?.isCompiled == true) {
                        collectTypeReferences(qualified)
                    } else {
                        qualified.collectDescendantsOfType<KtSimpleNameExpression>()
                    }
                refs.map { it.getReferencedName() }
                    .dropWhile { it == ROOT_PREFIX_FOR_IDE_RESOLUTION_MODE }
                    .joinToString(separator = ".")
                    .let(::FqName)
            }
        }
		log.debug("<<< Exiting getQualifierSelected(expression={},forQualifiedType={})", expression, forQualifiedType)
    }

    private fun collectTypeReferences(qualified: KtUserType): MutableList<KtNameReferenceExpression> {
		log.debug(">>> Entering collectTypeReferences(qualified={})", qualified)
        val refs = mutableListOf<KtNameReferenceExpression>()
        fun collectFragments(type: KtUserType) {
			log.debug(">>> Entering collectFragments(type={})", type)
            type.qualifier?.let { collectFragments(it) }
            refs.add(type.referenceExpression as? KtNameReferenceExpression ?: return)
			log.debug("<<< Exiting collectFragments(type={})", type)
        }

        collectFragments(qualified)
        return refs
    }

    /**
     * Returns `false` when [this] points to the last qualifier in a [KtUserType]
     * expression, and `true` otherwise.
     *
     * For example, if the type is `First.Second.Third`, it will yield `false` for `Third`, and `true` for `First` and `Second`.
     *
     * N.B. If the type is incomplete and looks like `First.Second.Third.` (note the last dot),
     * then this function yields `false` for `Third`.
     */
    private fun KtSimpleNameExpression.isPartOfUserTypeRefQualifier(): Boolean {
		log.debug(">>> Entering isPartOfUserTypeRefQualifier()")
        var parent = parent
        while (parent is KtUserType) {
            if (parent.referenceExpression == null) break

            if (parent.referenceExpression !== this) return true
            parent = parent.parent
        }
		log.debug("<<< Exiting isPartOfUserTypeRefQualifier()")
        return false
    }


    fun getSymbolsByNameArgumentExpression(
        expression: KtSimpleNameExpression,
        analysisSession: KaFirSession,
        symbolBuilder: KaSymbolByFirBuilder,
    ): List<KaSymbol> {
		log.debug(">>> Entering getSymbolsByNameArgumentExpression(expression={},analysisSession={},symbolBuilder={})", expression, analysisSession, symbolBuilder)
        val ktValueArgumentName = expression.parent as? KtValueArgumentName ?: return emptyList()
        val ktValueArgument = ktValueArgumentName.parent as? KtValueArgument ?: return emptyList()
        val ktValueArgumentList = ktValueArgument.parent as? KtValueArgumentList ?: return emptyList()
        val ktCallExpression = ktValueArgumentList.parent as? KtCallElement ?: return emptyList()

        val firCall = ktCallExpression.getOrBuildFir(analysisSession.resolutionFacade)?.unwrapSafeCall() as? FirCall ?: return emptyList()
        val parameter = firCall.findCorrespondingParameter(ktValueArgumentName.asName)
		log.debug("<<< Exiting getSymbolsByNameArgumentExpression(expression={},analysisSession={},symbolBuilder={})", expression, analysisSession, symbolBuilder)
        return listOfNotNull(parameter?.buildSymbol(symbolBuilder))
    }

    private fun FirCall.findCorrespondingParameter(name: Name): FirValueParameter? {
		log.debug(">>> Entering findCorrespondingParameter(name={})", name)
		log.debug("<<< Exiting findCorrespondingParameter(name={})", name)
        return resolvedArgumentMappingIncludingContextArguments?.values?.firstOrNull { it.name == name }
    }


    /**
     * Returns a list of [KaSymbol]s that can be resolved from the given [FirResolvedImport].
     *
     * [getSymbolsByResolvedImport] only covers simple imports, but not star imports.
     */
    fun getSymbolsByResolvedImport(
        expression: KtSimpleNameExpression,
        builder: KaSymbolByFirBuilder,
        fir: FirResolvedImport,
		log.debug(">>> Entering getSymbolsByResolvedImport(expression={},builder={},fir={},session={})", expression, builder, fir, session)
		log.debug("getSymbolsByResolvedImport(expression={},builder={},fir={},session={}): importedFqName → {}", expression, builder, fir, session, importedFqName)
		log.debug("getSymbolsByResolvedImport(expression={},builder={},fir={},session={}): isAllUnder → {}", expression, builder, fir, session, isAllUnder)
		log.debug("getSymbolsByResolvedImport(expression={},builder={},fir={},session={}): delegate → {}", expression, builder, fir, session, delegate)
		log.debug("getSymbolsByResolvedImport(expression={},builder={},fir={},session={}): relativeParentClassName → {}", expression, builder, fir, session, relativeParentClassName)
		log.debug("<<< Exiting getSymbolsByResolvedImport(expression={},builder={},fir={},session={})", expression, builder, fir, session)
        session: FirSession,
    ): List<KaSymbol> {
        // If the selected `FqName` is a known package name, we don't need to search for classes or callables. We only start resolution of
        // classes/callables at the boundary between the package FQ name and class/callable names.
        val selectedFqName = getQualifierSelected(expression, forQualifiedType = false)
        val packageFqName = fir.packageFqName
        if (packageFqName.startsWith(selectedFqName)) {
            return listOf(builder.createPackageSymbol(selectedFqName))
        }

        val fullFqName = fir.importedFqName
        val rawImportForSelectedFqName = buildImport {
            importedFqName = selectedFqName
            isAllUnder = false
        }

        // For e.g. a selected name `org.example.MyClass.NestedClass`, we need `MyClass` for the relative parent class name, as we are
        // always dealing with simple imports.
        val parentClassNames = selectedFqName.pathSegments()
            .slice(packageFqName.pathSegments().size until (selectedFqName.pathSegments().size - 1))
            .map(Name::asString)
            .takeIf { it.isNotEmpty() }

        val resolvedImport = buildResolvedImport {
            delegate = rawImportForSelectedFqName
			log.debug("getSymbolsByResolvedImport(expression={},builder={},fir={},session={}): packageFqName → {}", expression, builder, fir, session, packageFqName)
            log.debug("getSymbolsByResolvedImport(expression={},builder={},fir={},session={}): this.packageFqName → {}", expression, builder, fir, session, this.packageFqName)
            this.packageFqName = packageFqName
            this.relativeParentClassName = parentClassNames?.let { FqName.fromSegments(it) }
        }

        val scope = FirExplicitSimpleImportingScope(listOf(resolvedImport), session, ScopeSession())
        val selectedName = resolvedImport.importedName ?: return emptyList()

        // We don't need to build a package symbol here because the selected `FqName` is definitely a class or callable name. If it was not,
        // the package name check above would have caught it.
        return buildList {
            if (selectedFqName == fullFqName) {
                // callables cannot be used as receiver expressions in imports
                scope.processFunctionsByName(selectedName) { add(it.fir.buildSymbol(builder)) }
                scope.processPropertiesByName(selectedName) { add(it.fir.buildSymbol(builder)) }
            }
            scope.processClassifiersByName(selectedName) { addIfNotNull(it.fir.buildSymbol(builder)) }
        }
    }

    fun getSymbolsForResolvedTypeRef(
        fir: FirResolvedTypeRef,
        expression: KtSimpleNameExpression,
        session: FirSession,
        symbolBuilder: KaSymbolByFirBuilder,
    ): List<KaSymbol> {
		log.debug(">>> Entering getSymbolsForResolvedTypeRef(fir={},expression={},session={},symbolBuilder={})", fir, expression, session, symbolBuilder)
        if (!expression.isPartOfUserTypeRefQualifier()) {
            return listOfNotNull(fir.toTargetSymbol(session, symbolBuilder))
        }

        if (fir is FirErrorTypeRef) {
            tryGettingSymbolFromPartiallyResolvedType(fir, expression, session, symbolBuilder).ifNotEmpty { return this }
		log.debug("<<< Exiting getSymbolsForResolvedTypeRef(fir={},expression={},session={},symbolBuilder={})", fir, expression, session, symbolBuilder)
            return listOfNotNull(getPackageSymbolFor(expression, symbolBuilder))
        }

        fun unwrapType(type: PsiElement?): KtTypeElement = when (type) {
			log.debug(">>> Entering unwrapType(type={})", type)
            is KtTypeReference -> unwrapType(type.typeElement)
            is KtNullableType -> type.innerType
            is KtTypeElement -> type
            is KtNameReferenceExpression -> unwrapType(type.parent)
            else -> unexpectedElementError<PsiElement>(type)
        } ?: unexpectedElementError<PsiElement>(type)

        val ktTypeElementFromFirType = unwrapType(fir.psi)

        val classifiersToSkip = expression.parents.takeWhile { it != ktTypeElementFromFirType }.count()

        // We use abbreviated type here for the case of nested type aliases
        var classifier: FirClassifierSymbol<*>? = fir.coneType.abbreviatedTypeOrSelf.toSymbol(session)
        repeat(classifiersToSkip) {
            classifier = classifier?.getContainingClassSymbol()
        }

        val firClassSymbol = classifier
            ?: return listOfNotNull(getPackageSymbolFor(expression, symbolBuilder))
        return listOf(symbolBuilder.classifierBuilder.buildClassifierSymbol(firClassSymbol))
    }

    private tailrec fun tryGettingSymbolFromPartiallyResolvedType(
        typeRef: FirTypeRef?,
        expression: KtSimpleNameExpression,
        session: FirSession,
        symbolBuilder: KaSymbolByFirBuilder,
    ): List<KaSymbol> {
		log.debug(">>> Entering tryGettingSymbolFromPartiallyResolvedType(typeRef={},expression={},session={},symbolBuilder={})", typeRef, expression, session, symbolBuilder)
		log.debug("<<< Exiting tryGettingSymbolFromPartiallyResolvedType(typeRef={},expression={},session={},symbolBuilder={})", typeRef, expression, session, symbolBuilder)
        return when (typeRef) {
            null -> emptyList()
            is FirErrorTypeRef -> {
                tryGettingSymbolFromPartiallyResolvedType(
                    typeRef.partiallyResolvedTypeRef,
                    expression,
                    session,
                    symbolBuilder,
                )
            }
            is FirResolvedTypeRef -> {
                getSymbolsForResolvedTypeRef(typeRef, expression, session, symbolBuilder)
            }
            else -> throwUnexpectedFirElementError(
                typeRef,
                ktElement = null,
                FirErrorTypeRef::class,
                FirResolvedTypeRef::class
            )
			log.debug("tryGettingSymbolFromPartiallyResolvedType(typeRef={},expression={},session={},symbolBuilder={}): ktElement → {}", typeRef, expression, session, symbolBuilder, ktElement)
        }
    }

    fun getSymbolsForResolvedQualifier(
        fir: FirResolvedQualifier,
        expression: KtSimpleNameExpression,
        session: FirSession,
		log.debug(">>> Entering getSymbolsForResolvedQualifier(fir={},expression={},session={},symbolBuilder={})", fir, expression, session, symbolBuilder)
		log.debug("<<< Exiting getSymbolsForResolvedQualifier(fir={},expression={},session={},symbolBuilder={})", fir, expression, session, symbolBuilder)
        symbolBuilder: KaSymbolByFirBuilder,
    ): List<KaSymbol> {
        val referencedSymbol = when (val symbol = fir.qualifierSymbol) {
            // Note: we want to consider the companion object only for regular class qualifiers (and not for typealiased ones)
            is FirRegularClassSymbol if (fir.resolvedToCompanionObject) -> symbol.companionObjectSymbol
            else -> symbol
        }
        if (referencedSymbol == null) {
            // If referencedSymbol is null, it means the reference goes to a package.
            val parent = expression.parent as? KtDotQualifiedExpression ?: return emptyList()
            val fqNameSegments =
                when (expression) {
                    parent.selectorExpression -> parent.fqNameSegments() ?: return emptyList()
                    parent.receiverExpression -> listOf(expression.getReferencedName())
                    else -> return emptyList()
                }
            return listOfNotNull(symbolBuilder.createPackageSymbolIfOneExists(FqName.fromSegments(fqNameSegments)))
        }
        val referencedClass = referencedSymbol.fir
        val referencedSymbolsByFir = listOfNotNull(symbolBuilder.buildSymbol(referencedSymbol))
        val fullQualifiedAccess = when (val psi = fir.source.psi) {
            // for cases like `Foo.Bar()`, where `Foo.Bar` is an object, and `Foo.Bar()` is a call to `invoke` operator
            is KtSimpleNameExpression -> psi.getQualifiedElement()
            else -> psi
        }
        if (fullQualifiedAccess !is KtDotQualifiedExpression) return referencedSymbolsByFir

        // When the source of an `FirResolvedQualifier` is a KtDotQualifiedExpression, we need to manually break up the qualified access and
        // resolve individual parts of it because in FIR, the entire qualified access is one element.
        if (referencedClass.isLocal) {
            // TODO: handle local classes after KT-47135 is fixed
            return referencedSymbolsByFir
        } else {
            var qualifiedAccess: KtDotQualifiedExpression = fullQualifiedAccess
            val referencedClassId =
                if ((referencedClass as? FirRegularClass)?.isCompanion == true) {
                    val deepestQualifier = qualifiedAccess.selectorExpression?.referenceExpression() as? KtNameReferenceExpression

                    // If we're looking for the deepest qualifier, then just resolve to the companion
                    if (expression === deepestQualifier) return referencedSymbolsByFir

                    if (fir.resolvedToCompanionObject) {
                        // this flag is true only when companion object is resolved through its containing class name,
                        // so we want to drop companion object own name from the classId
                        referencedClass.classId.outerClassId ?: return referencedSymbolsByFir
                    } else {
                        referencedClass.classId // ?: return referencedSymbolsByFir
                    }
                } else {
                    referencedClass.classId
                }
            val qualifiedAccessSegments = qualifiedAccess.fqNameSegments() ?: return referencedSymbolsByFir

            fun referencedClassIdAndQualifiedAccessMatch(
                qualifiedAccessSegments: List<String>,
            ): Boolean {
				log.debug(">>> Entering referencedClassIdAndQualifiedAccessMatch(qualifiedAccessSegments={})", qualifiedAccessSegments)
                val referencedClassIdSegments =
                    referencedClassId.asSingleFqName().pathSegments()
                        .takeLast(qualifiedAccessSegments.size)
                        .map { it.identifierOrNullIfSpecial }
				log.debug("<<< Exiting referencedClassIdAndQualifiedAccessMatch(qualifiedAccessSegments={})", qualifiedAccessSegments)
                return referencedClassIdSegments == qualifiedAccessSegments
            }

            if (!referencedClassIdAndQualifiedAccessMatch(qualifiedAccessSegments)) {
                // Referenced ClassId and qualified access (from source PSI) could be not identical if an import alias is involved.
                // E.g., test.pkg.R.string.hello v.s. coreR.string.hello where test.pkg.R is imported as coreR
                // Since an import alias ends with a simple identifier (i.e., can't be non-trivial dotted qualifier), we can safely assume
                // that the first segment of the qualified access could be the import alias if any. Then, we can still compare the
                // remaining parts.
                // E.g., coreR.string.hello
                //   -> string.hello (drop the first segment)
                //   test.pkg.R.string.hello
                //   -> string.hello (take last two segments, where the size is determined by the size of qualified access minus 1)
                val fixedQualifiedAccessSegments = qualifiedAccessSegments.drop(1)
                assert(referencedClassIdAndQualifiedAccessMatch(fixedQualifiedAccessSegments)) {
                    "Referenced classId $referencedClassId should end with qualifiedAccess expression ${qualifiedAccess.text} "
                }
            }

            // In the code below, we always maintain the contract that `classId` and `qualifiedAccess` should stay "in-sync", i.e. they
            // refer to the same class and classId should be null if `qualifiedAccess` references to a package.
            var classId: ClassId? = referencedClassId

            // Handle nested classes.
            while (classId != null) {
                if (expression === qualifiedAccess.selectorExpression?.referenceExpression()) {
                    return listOfNotNull(classId.toTargetPsi(session, symbolBuilder))
                }
                val outerClassId = classId.outerClassId
                val receiverExpression = qualifiedAccess.receiverExpression
                if (receiverExpression !is KtDotQualifiedExpression) {
                    // If the receiver is not a KtDotQualifiedExpression, it means we are hitting the end of nested receivers. In other
                    // words, this receiver expression should be pointing at an unqualified name of a class, whose class ID is
                    // `outerClassId`.
                    if (receiverExpression == expression) {
                        // If there is still an outer class, then return symbol of that class
                        outerClassId?.let { return listOfNotNull(it.toTargetPsi(session, symbolBuilder)) }
                        // Otherwise, it should be a package, so we return that
                        return listOfNotNull(symbolBuilder.createPackageSymbolIfOneExists(classId.packageFqName))
                    } else {
                        // This is unexpected. The code probably contains some weird structures. In this case, we just fail the resolution
                        // with zero results.
                        return emptyList()
                    }
                }
                qualifiedAccess = receiverExpression
                classId = outerClassId
            }

            // Handle package names
            var packageFqName = referencedClassId.packageFqName

            while (!packageFqName.isRoot) {
                if (expression === qualifiedAccess.selectorExpression) {
                    return listOfNotNull(symbolBuilder.createPackageSymbolIfOneExists(packageFqName))
                }
                val parentPackageFqName = packageFqName.parent()
                val receiverExpression = qualifiedAccess.receiverExpression
                if (receiverExpression !is KtDotQualifiedExpression) {
                    // If the receiver is not a KtDotQualifiedExpression, it means we are hitting the end of nested receivers. In other
                    // words, this receiver expression should be pointing at a top-level package now.
                    if (receiverExpression == expression) {
                        return listOfNotNull(symbolBuilder.createPackageSymbolIfOneExists(parentPackageFqName))
                    } else {
                        // This is unexpected. The code probably contains some weird structures. In this case, we just fail the resolution
                        // with zero results.
                        return emptyList()
                    }
                }
                qualifiedAccess = receiverExpression
                packageFqName = parentPackageFqName
            }
            return referencedSymbolsByFir
        }
    }

    /**
     * Returns the segments of a qualified access PSI. For example, given `foo.bar.OuterClass.InnerClass`, this returns `["foo", "bar",
     * "OuterClass", "InnerClass"]`.
     */
    fun KtDotQualifiedExpression.fqNameSegments(): List<String>? {
		log.debug(">>> Entering fqNameSegments()")
        val qualifiers = generateSequence(this as KtExpression) { (it as? KtDotQualifiedExpression)?.receiverExpression }
            .map { (it as? KtDotQualifiedExpression)?.selectorExpression ?: it }
            .toList()
            .asReversed()

        val qualifyingReferences = qualifiers.mapIndexed { index, qualifier ->
            // We want to handle qualified calls like `foo.Bar.Baz()`, but not like `foo.Bar().Baz()`
            if (qualifier is KtCallExpression && index != qualifiers.lastIndex) return null

            qualifier.referenceExpression() as? KtNameReferenceExpression ?: return null
        }

		log.debug("<<< Exiting fqNameSegments()")
        return qualifyingReferences.map { it.getReferencedName() }
    }
}
