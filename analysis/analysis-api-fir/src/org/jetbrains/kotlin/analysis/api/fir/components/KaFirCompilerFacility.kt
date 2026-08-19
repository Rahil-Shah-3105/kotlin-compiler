/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.components

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.findFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.KtPsiSourceFile
import org.jetbrains.kotlin.KtRealPsiSourceElement
import org.jetbrains.kotlin.KtSourceFile
import org.jetbrains.kotlin.analysis.api.KaImplementationDetail
import org.jetbrains.kotlin.analysis.api.compilation.*
import org.jetbrains.kotlin.analysis.api.compile.KaCodeFragmentCapturedValue
import org.jetbrains.kotlin.analysis.api.diagnostics.KaDiagnostic
import org.jetbrains.kotlin.analysis.api.diagnostics.KaDiagnosticWithPsi
import org.jetbrains.kotlin.analysis.api.fir.KaFirSession
import org.jetbrains.kotlin.analysis.api.fir.components.compilation.CodeFragmentContextDeclarationCache
import org.jetbrains.kotlin.analysis.api.impl.base.components.*
import org.jetbrains.kotlin.analysis.api.impl.base.util.KaBaseCompiledFileForOutputFile
import org.jetbrains.kotlin.analysis.api.impl.base.util.KaNonBoundToPsiErrorDiagnostic
import org.jetbrains.kotlin.analysis.api.internals.KaInternalsCompilerFacility
import org.jetbrains.kotlin.analysis.api.lifetime.withValidityAssertion
import org.jetbrains.kotlin.analysis.api.platform.projectStructure.KaDanglingFileModuleImpl
import org.jetbrains.kotlin.analysis.api.platform.projectStructure.KotlinCompilerPluginsProvider
import org.jetbrains.kotlin.analysis.api.platform.projectStructure.KotlinModuleDependentsProvider
import org.jetbrains.kotlin.analysis.api.platform.projectStructure.KotlinModuleOutputProvider
import org.jetbrains.kotlin.analysis.api.projectStructure.*
import org.jetbrains.kotlin.analysis.low.level.api.fir.LLFirInternals
import org.jetbrains.kotlin.analysis.low.level.api.fir.api.*
import org.jetbrains.kotlin.analysis.low.level.api.fir.compile.*
import org.jetbrains.kotlin.analysis.low.level.api.fir.element.builder.getNonLocalContainingOrThisDeclaration
import org.jetbrains.kotlin.analysis.low.level.api.fir.projectStructure.llFirModuleData
import org.jetbrains.kotlin.analysis.low.level.api.fir.sessions.LLFirSession
import org.jetbrains.kotlin.analysis.low.level.api.fir.util.*
import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.backend.jvm.*
import org.jetbrains.kotlin.builtins.DefaultBuiltIns
import org.jetbrains.kotlin.builtins.StandardNames
import org.jetbrains.kotlin.cli.create
import org.jetbrains.kotlin.codegen.ClassBuilderFactories
import org.jetbrains.kotlin.codegen.state.CompiledCodeProvider
import org.jetbrains.kotlin.codegen.state.GenerationState
import org.jetbrains.kotlin.config.CommonConfigurationKeys
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.JvmTarget
import org.jetbrains.kotlin.config.LanguageVersionSettings
import org.jetbrains.kotlin.diagnostics.*
import org.jetbrains.kotlin.diagnostics.impl.BaseDiagnosticsCollector
import org.jetbrains.kotlin.diagnostics.impl.DiagnosticsCollectorImpl
import org.jetbrains.kotlin.fir.*
import org.jetbrains.kotlin.fir.analysis.diagnostics.FirErrors
import org.jetbrains.kotlin.fir.analysis.diagnostics.toFirDiagnostics
import org.jetbrains.kotlin.fir.backend.*
import org.jetbrains.kotlin.fir.backend.jvm.FirJvmBackendClassResolver
import org.jetbrains.kotlin.fir.backend.jvm.FirJvmBackendExtension
import org.jetbrains.kotlin.fir.backend.jvm.FirJvmVisibilityConverter
import org.jetbrains.kotlin.fir.backend.jvm.JvmFir2IrExtensions
import org.jetbrains.kotlin.fir.backend.utils.CodeFragmentConversionData
import org.jetbrains.kotlin.fir.backend.utils.ConversionTypeOrigin
import org.jetbrains.kotlin.fir.backend.utils.InjectedValue
import org.jetbrains.kotlin.fir.declarations.FirCodeFragment
import org.jetbrains.kotlin.fir.declarations.FirFile
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.FirResolvePhase
import org.jetbrains.kotlin.fir.declarations.utils.hasBody
import org.jetbrains.kotlin.fir.diagnostics.ConeSyntaxDiagnostic
import org.jetbrains.kotlin.fir.expressions.FirAnonymousFunctionExpression
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirLoop
import org.jetbrains.kotlin.fir.expressions.FirReturnExpression
import org.jetbrains.kotlin.fir.lazy.AbstractFir2IrLazyDeclaration
import org.jetbrains.kotlin.fir.pipeline.*
import org.jetbrains.kotlin.fir.references.FirReference
import org.jetbrains.kotlin.fir.references.FirThisReference
import org.jetbrains.kotlin.fir.references.toResolvedSymbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.fir.symbols.lazyResolveToPhaseRecursively
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.visitors.FirDefaultVisitorVoid
import org.jetbrains.kotlin.ir.PsiIrFileEntry
import org.jetbrains.kotlin.ir.backend.jvm.serialization.JvmIrMangler
import org.jetbrains.kotlin.ir.declarations.*
import org.jetbrains.kotlin.ir.descriptors.IrBasedDeclarationDescriptor
import org.jetbrains.kotlin.ir.descriptors.IrBasedReceiverParameterDescriptor
import org.jetbrains.kotlin.ir.descriptors.IrBasedValueParameterDescriptor
import org.jetbrains.kotlin.ir.descriptors.IrBasedVariableDescriptor
import org.jetbrains.kotlin.ir.symbols.IrClassSymbol
import org.jetbrains.kotlin.ir.symbols.IrSymbol
import org.jetbrains.kotlin.ir.symbols.UnsafeDuringIrConstructionAPI
import org.jetbrains.kotlin.ir.types.IrSimpleType
import org.jetbrains.kotlin.ir.util.classId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.platform.TargetPlatform
import org.jetbrains.kotlin.platform.isCommon
import org.jetbrains.kotlin.platform.jvm.JvmPlatforms
import org.jetbrains.kotlin.platform.jvm.isJvm
import org.jetbrains.kotlin.psi.*
import org.jetbrains.kotlin.utils.addIfNotNull
import org.jetbrains.kotlin.utils.addToStdlib.runIf
import org.jetbrains.kotlin.utils.exceptions.errorWithAttachment
import org.jetbrains.kotlin.utils.exceptions.rethrowIntellijPlatformExceptionIfNeeded
import org.jetbrains.kotlin.utils.exceptions.withPsiEntry
import org.jetbrains.kotlin.utils.yieldIfNotNull
import java.util.*
import org.slf4j.LoggerFactory

/**
 * A source file to be compiled as a part of some [ChunkToCompile].
 */
private class FileToCompile(val ktFile: KtFile, val firFile: FirFile)

/**
 * A set of files to be compiled together.
 *
 * @param kind A chunk kind.
 * @param mainFile The main file if a chunk is the [ChunkKind.MAIN] one, or `null` otherwise.
 * @param hasCodeFragments Whether [files] contain at least one code fragment.
 * @param attachPrecompiledBinaries Whether to attach compiled bytecode of the module instead of compiling the module files.
 * @param files Selected files that are either from the same module or should be compiled as they are from the same module.
 */
private class ChunkToCompile(
    val kind: ChunkKind,
    val mainFile: KtFile?,
    val hasCodeFragments: Boolean,
    val attachPrecompiledBinaries: Boolean,
    val files: List<FileToCompile>
)

private enum class ChunkKind {
    /** A chunk with the main file (a file for which compilation is requested). */
    MAIN,

    /** A chunk with the context of the main file. */
    CONTEXT,

    /**
     * A chunk with files required to be compiled prior to the main file compilation.
     */
    DEPENDENCY
}

private val USE_STDLIB_BUILD_OUTPUT: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
    Registry.`is`("kotlin.analysis.compilerFacility.useStdlibBuildOutput", true)
}

internal class KaFirCompilerFacility(
    override val analysisSessionProvider: () -> KaFirSession
) : KaBaseSessionComponent<KaFirSession>(), KaInternalsCompilerFacility, KaFirSessionComponent {
    @OptIn(KaImplementationDetail::class)
    override fun compile(file: KtFile, options: KaCompilationOptions): KaCompilationResult = withPsiValidityAssertion(file) {
		log.debug(">>> Entering compile(file={},options={})", file, options)
        val opts = options as KaBaseCompilationOptions
		log.debug("<<< Exiting compile(file={},options={})", file, options)
        return withPsiValidityAssertion(file) {
            compileWithRetry(file, opts)
        }
    }

    @OptIn(KaImplementationDetail::class)
    override fun createCompilationOptions(init: KaCompilationOptionsBuilder.() -> Unit): KaCompilationOptions = withValidityAssertion {
		log.debug(">>> Entering createCompilationOptions(init={})", init)
		log.debug("<<< Exiting createCompilationOptions(init={})", init)
        return KaBaseCompilationOptionsBuilder(token, CompilerConfiguration.create()).apply(init).build()
    }

    @OptIn(KaImplementationDetail::class)
    override fun modify(options: KaCompilationOptions, init: KaCompilationOptionsBuilder.() -> Unit): KaCompilationOptions = withValidityAssertion {
		log.debug(">>> Entering modify(options={},init={})", options, init)
		log.debug("<<< Exiting modify(options={},init={})", options, init)
        return (options as KaBaseCompilationOptions).modify(init)
    }

    private fun compileWithRetry(
        file: KtFile,
        options: KaBaseCompilationOptions,
    ): KaCompilationResult {
		log.debug(">>> Entering compileWithRetry(file={},options={})", file, options)
        val disabledIrExtensions = mutableListOf<Class<out IrGenerationExtension>>()
        val mutedExceptions = mutableListOf<Throwable>()
        while (true) {
            try {
                val result = compileUnsafe(file, options, disabledIrExtensions)
                if (mutedExceptions.isNotEmpty()) {
						log.debug("compileWithRetry(file={},options={}): errors → {}", file, options, errors)
						log.debug("compileWithRetry(file={},options={}): output → {}", file, options, output)
						log.debug("compileWithRetry(file={},options={}): canBeCached → {}", file, options, canBeCached)
						log.debug("compileWithRetry(file={},options={}): capturedValues → {}", file, options, capturedValues)
                    return when (result) {
                        is KaCompilationResult.Failure -> KaCompilationResult.Failure(
                            errors = result.errors,
                            mutedExceptions = mutedExceptions,
                        )
                        is KaCompilationResult.Success -> KaCompilationResult.Success(
                            output = result.output,
                            capturedValues = result.capturedValues,
                            canBeCached = result.canBeCached,
                            mutedExceptions = mutedExceptions,
                        )
                    }
                }
                return result
            } catch (e: IrGenerationExtensionException) {
				log.error("Exception in compileWithRetry(file={},options={}): {}", file, options, e.message, e)
                val extensionClass = e.extensionClass
                if (disabledIrExtensions.contains(extensionClass)) {
					log.warn("Throwing KaCodeCompilationException from compileWithRetry(file={},options={})", file, options)
                    throw KaCodeCompilationException(e) // very strange
                }
                mutedExceptions.add(e)
                disabledIrExtensions.add(extensionClass)
            } catch (e: Throwable) {
                rethrowIntellijPlatformExceptionIfNeeded(e)
                throw KaCodeCompilationException(e)
            }
        }
		log.debug("<<< Exiting compileWithRetry(file={},options={})", file, options)
    }

    private fun compileUnsafe(
        mainFile: KtFile,
        options: KaBaseCompilationOptions,
        disabledIrExtensions: List<Class<out IrGenerationExtension>>,
    ): KaCompilationResult {
        val syntaxErrors = SyntaxErrorReportingVisitor(analysisSession.firSession) { it.asKaDiagnostic() }
            .also(mainFile::accept).diagnostics

        if (syntaxErrors.isNotEmpty()) {
            return KaCompilationResult.Failure(syntaxErrors)
        }

        val mainFirFile = getFullyResolvedFirFile(mainFile)

        val inlineStackData = retrieveInlineStackData(mainFirFile, resolutionFacade, options.jvmExecutionStack)

        val codeFragmentMappings = runIf(mainFile is KtCodeFragment) {
            computeCodeFragmentMappings(
                mainFirFile,
                resolutionFacade,
                options.codeFragmentClassName,
                options.codeFragmentMethodName,
                inlineStackData.capturedReifiedTypeParameterMapping,
                inlineStackData.inlineLambdaParameterMapping
            )
        }

        val actualizer = createPlatformActualizer(options.moduleActualizer)
        val compilationPeerData = CompilationPeerCollector.process(
            buildList {
                add(mainFirFile)
                codeFragmentMappings?.capturedFiles?.forEach { add(getFullyResolvedFirFile(it)) }
            },
            actualizer
        )

        val chunkRegistrar = CompilationChunkRegistrar(mainFile, mainFirFile, actualizer)
        val chunks = collectCompilationChunks(chunkRegistrar, compilationPeerData, codeFragmentMappings)

        val registeredCodeProviders = ArrayList<CompiledCodeProvider>()

        val contextDeclarationCache = if (codeFragmentMappings != null) {
            // A code fragment may be moved to a different dangling file module, so here we cannot use the 'mainFile'
            val effectiveCodeFragment = chunks.values.last().mainFile as KtCodeFragment
            val contextDeclaration = effectiveCodeFragment.context?.getNonLocalContainingOrThisDeclaration()
            if (contextDeclaration != null) {
                CodeFragmentContextDeclarationCache(
                    contextDeclaration,
                    inlineStackData.firstNonInlineNonLocalFunInStack,
                    codeFragmentMappings.selfSymbols
                )
            } else null
        } else null

        val nonLocalReturnErrors = detectNonLocalReturnsInEvaluatingLambdas(inlineStackData)
        if (nonLocalReturnErrors.isNotEmpty()) {
			log.debug(">>> Entering detectNonLocalReturnsInEvaluatingLambdas(inlineStackData={})", inlineStackData)
			log.debug("<<< Exiting detectNonLocalReturnsInEvaluatingLambdas(inlineStackData={})", inlineStackData)
            return KaCompilationResult.Failure(nonLocalReturnErrors)
        }

        for ([module, chunk] in chunks) {
            ProgressManager.checkCanceled()

            val mainFile = chunk.mainFile
            if (mainFile != null) {
                // Do not check dependency files – even though there might be errors, it's OK as long as they don't affect the main file.
                // This is important for the code evaluation scenario, as people may modify code while debugging.
                // The downside is that we can get unexpected exceptions from the backend (that we wrap into KaCompilationResult.Failure).
                //
                // The chunk file might belong to another module than the use-site one (e.g., a code fragment which was moved to a different
                // dangling file module), so the module-agnostic 'LLResolutionFacade' is used here instead of the Analysis API endpoints.
                val diagnostics = mainFile.diagnostics(resolutionFacade, DiagnosticCheckerFilter.ONLY_DEFAULT_CHECKERS)
                    .filter { !it.isSuppressed }
                    .map { it.diagnostic }

                val errors = computeErrors(diagnostics.filterIsInstance<KtDiagnostic>().toList(), options.allowedErrorFilter)
                if (errors.isNotEmpty()) {
					log.debug(">>> Entering computeErrors(diagnostics={},allowedErrorFilter={})", diagnostics, allowedErrorFilter)
					log.debug("<<< Exiting computeErrors(diagnostics={},allowedErrorFilter={})", diagnostics, allowedErrorFilter)
                    return KaCompilationResult.Failure(errors)
                }
            }

            if (chunk.attachPrecompiledBinaries) {
                val targetModule = module.baseContextModuleOrSelf as? KaSourceModule
                if (targetModule != null) {
                    val outputDirectory = KotlinModuleOutputProvider.getInstance(project).getCompilationOutput(targetModule)
                    if (outputDirectory != null) {
                        registeredCodeProviders += KaFirDirectoryBasedCompiledCodeProvider(outputDirectory)
                    }
                }

                if (chunk.files.isEmpty()) {
                    continue
                }
            }

            val generateClassFilter = SelectedFilesGenerateClassFilter(
                files = chunk.files.map { it.ktFile },
                inlinedClasses = compilationPeerData.inlinedClasses
            )
			log.debug("compileUnsafe(mainFile={},options={},disabledIrExtensions={}): files → {}", mainFile, options, disabledIrExtensions, files)
			log.debug("compileUnsafe(mainFile={},options={},disabledIrExtensions={}): inlinedClasses → {}", mainFile, options, disabledIrExtensions, inlinedClasses)

            val result = compileChunk(
                module,
                chunk,
                options,
                codeFragmentMappings?.takeIf { chunk.hasCodeFragments },
                generateClassFilter,
                KaFirDelegatingCompiledCodeProvider(registeredCodeProviders),
                contextDeclarationCache,
                disabledIrExtensions,
            )

            when (result) {
				private val log = LoggerFactory.getLogger(KaFirCompilerFacility::class.java)
                is KaCompilationResult.Failure -> return result
                is KaCompilationResult.Success if chunk.kind == ChunkKind.MAIN -> return result
                is KaCompilationResult.Success -> {
                    val classMap = buildMap {
                        for (compiledFile in result.output) {
                            val className = getInternalClassName(compiledFile.path) ?: continue

                            // `GenerationState.inlineCache` uses the path to class files without ".class" as a key.
                            // For example,
                            //  - The key for `Foo` class in `com.example.foo` package is `com/example/foo/Foo`.
                            //  - The key for a companion object of `Foo` in `com.example.foo` package is `com/example/foo/Foo$Companion`.
                            //  - The key for an inner class `Inner` of `Foo` in `com.example.foo` package is `com/example/foo/Foo$Inner`.
                            put(className, compiledFile.content)
                        }
                    }

                    registeredCodeProviders += KaFirDependencyCompiledCodeProvider(classMap)
                }
            }
        }

        errorWithAttachment("Unexpectedly skipped the main file") {
            withPsiEntry("file", mainFile)
        }
		log.debug("<<< Exiting compileUnsafe(mainFile={},options={},disabledIrExtensions={})", mainFile, options, disabledIrExtensions)
    }

    private fun detectNonLocalReturnsInEvaluatingLambdas(inlineStackData: InlineStackData): List<KaDiagnostic> {
        val reporter = DiagnosticsCollectorImpl()
        inlineStackData.inlineLambdaParameterMapping.values.forEach {

            val lambda = it.expr as? FirAnonymousFunctionExpression ?: return@forEach

            val context = object : DiagnosticContext {
                override val containingFile: KtSourceFile?
                    get() = lambda.psi?.containingFile?.let(::KtPsiSourceFile)

                override fun isDiagnosticSuppressed(diagnostic: KtDiagnostic) = false

                override val languageVersionSettings: LanguageVersionSettings
                    get() = analysisSession.firSession.languageVersionSettings
            }

            lambda.accept(object : FirDefaultVisitorVoid() {

				log.debug(">>> Entering isDiagnosticSuppressed(diagnostic={})", diagnostic)
                val allowedReturnTargets = mutableListOf<FirTargetElement>()
				log.debug("<<< Exiting isDiagnosticSuppressed(diagnostic={})", diagnostic)

                override fun visitElement(element: FirElement) {
					log.debug(">>> Entering visitElement(element={})", element)
                    if (element is FirLoop || element is FirFunction) {
                        allowedReturnTargets.add(element)
                    }
                    element.acceptChildren(this)
                    if (element is FirLoop || element is FirFunction) {
                        allowedReturnTargets.removeLast()
                    }
					log.debug("<<< Exiting visitElement(element={})", element)
                }

                override fun visitReturnExpression(returnExpression: FirReturnExpression) {
					log.debug(">>> Entering visitReturnExpression(returnExpression={})", returnExpression)
                    val targetElement = returnExpression.target.labeledElement
                    if (targetElement !in allowedReturnTargets) {
                        reporter.reportOn(returnExpression.source, FirErrors.RETURN_NOT_ALLOWED, context)
                    }
                    returnExpression.acceptChildren(this)
					log.debug("<<< Exiting visitReturnExpression(returnExpression={})", returnExpression)
                }
            }, null)
        }
        return computeErrors(reporter.diagnostics) { false }
    }

    private fun getInternalClassName(classFilePath: String): String? {
		log.debug(">>> Entering getInternalClassName(classFilePath={})", classFilePath)
        if (classFilePath.endsWith(".class", ignoreCase = true)) {
		log.debug("<<< Exiting getInternalClassName(classFilePath={})", classFilePath)
            return classFilePath.dropLast(".class".length)
        }
        return null
    }

    private fun collectCompilationChunks(
        chunkRegistrar: CompilationChunkRegistrar,
        compilationPeerData: CompilationPeerData,
		log.debug(">>> Entering collectCompilationChunks(chunkRegistrar={},compilationPeerData={},codeFragmentMappings=<redacted>)", chunkRegistrar, compilationPeerData)
		log.debug("<<< Exiting collectCompilationChunks(chunkRegistrar={},compilationPeerData={},codeFragmentMappings=<redacted>)", chunkRegistrar, compilationPeerData)
        codeFragmentMappings: CodeFragmentMappings?
    ): Map<KaModule, ChunkToCompile> {
        for ([module, files] in compilationPeerData.peers) {
            for (file in files) {
                chunkRegistrar.submit(file, module)
            }
        }

        if (codeFragmentMappings != null) {
            for (capturedFile in codeFragmentMappings.capturedFiles) {
                val module = resolutionFacade.getModule(capturedFile)
                chunkRegistrar.submit(capturedFile, module)
            }
        }

        return chunkRegistrar.computeChunks()
    }

    /**
     * Configuration of a compilation chunk to be created.
     *
     * @param effectiveModule The module to which all files in the chunk either belong or have as a context.
     * @param kind Whether the chunk contains the main file (a file for which compilation was requested), its context or a dependency.
     * @param isDanglingChild Whether a new dangling module with the [effectiveModule] as a context module must be created, instead of reusing
     *   [effectiveModule] where possible.
     * @param attachPrecompiledBinaries Whether to attach compiled bytecode of the module instead of compiling the module files.
     */
    private data class ChunkSpec(
        val originalModule: KaModule,
        val effectiveModule: KaModule,
        val kind: ChunkKind,
        val isDanglingChild: Boolean,
        val attachPrecompiledBinaries: Boolean,
    )

    /**
     * A facility for splitting the list of input files into chunks.
     *
     * Here is how to use it:
     * 1. Call [submit], passing every file to compile (including the dependencies).
     * 2. Call [computeChunks] to get the resulting map of chunks.
     *
     * @param originalMainFile The unmodified [KtFile] for the main file.
     * @param originalMainFirFile The [FirFile] representing the [originalMainFile].
     * @param actualizer The provider of implementation counterparts for common modules.
     */
    private inner class CompilationChunkRegistrar(
        private val originalMainFile: KtFile,
        private val originalMainFirFile: FirFile,
        private val actualizer: LLPlatformActualizer?
    ) {
        private val originalMainModule = originalMainFirFile.llFirModuleData.ktModule
        private val originalMainContextModule = (originalMainModule as? KaDanglingFileModule)?.contextModule

        private val submittedChunks = LinkedHashMap<ChunkSpec, MutableSet<KtFile>>()

        /**
         * Attach the file to the appropriate chunk.
         * The [module] parameter is used for optimization, and it corresponds to [LLResolutionFacade.getModule] called on the [file].
         */
        fun submit(file: KtFile, module: KaModule) {
			log.debug(">>> Entering submit(file={},module={})", file, module)
            val chunkKind = when (module) {
                originalMainModule -> ChunkKind.MAIN
                originalMainContextModule -> ChunkKind.CONTEXT
                else -> ChunkKind.DEPENDENCY
            }

            val attachPrecompiledBinaries = shouldAttachPrecompiledBinaries(file)
			log.debug("<<< Exiting submit(file={},module={})", file, module)

            fun register(spec: ChunkSpec, file: KtFile, alwaysAttachFile: Boolean = false) {
				log.debug(">>> Entering register(spec={},file={},alwaysAttachFile={})", spec, file, alwaysAttachFile)
                val chunkSpec = submittedChunks.getOrPut(spec, ::LinkedHashSet)

                // Even if precompiled binaries should be attached instead of source files, still attach dangling files.
                // Covered scenario: debugging the 'kotlin-stdlib' implementation.
                if (alwaysAttachFile || !attachPrecompiledBinaries) {
                    chunkSpec.add(file)
                }
				log.debug("<<< Exiting register(spec={},file={},alwaysAttachFile={})", spec, file, alwaysAttachFile)
            }

            when {
                module is KaDanglingFileModule -> {
                    if (module.isSupported) {
                        val spec = ChunkSpec(
                            originalModule = module,
                            effectiveModule = module,
                            kind = chunkKind,
                            isDanglingChild = false,
                            attachPrecompiledBinaries = attachPrecompiledBinaries
                        )
                        register(spec, file, alwaysAttachFile = true)
                    } else {
                        val spec = ChunkSpec(
                            originalModule = module,
                            effectiveModule = substitute(module.contextModule),
                            kind = chunkKind,
                            isDanglingChild = true,
                            attachPrecompiledBinaries = attachPrecompiledBinaries
                        )
                        register(spec, file, alwaysAttachFile = true)
                    }
                }

                module.isSupported && chunkKind != ChunkKind.MAIN -> {
                    val spec = ChunkSpec(
                        originalModule = module,
                        effectiveModule = module,
                        kind = chunkKind,
                        isDanglingChild = false,
                        attachPrecompiledBinaries = attachPrecompiledBinaries
                    )
                    register(spec, file)
                }

                else -> {
                    val substitutedModule = substitute(module)
                    // If the module is still not a JVM one, we have to create a dangling file module for it, as the JVM compiler
                    // cannot compile files from common modules. More precisely, it can consume files with 'expect' declarations,
                    // but dependencies of common modules are also common. From those, the backend cannot get the required information
                    // (JVM facade class names, bytecode for inlining, and so on).
                    val spec = ChunkSpec(
                        originalModule = module,
                        effectiveModule = substitutedModule,
                        kind = chunkKind,
                        isDanglingChild = module != substitutedModule || !module.targetPlatform.isJvm(),
                        attachPrecompiledBinaries = attachPrecompiledBinaries
                    )
                    register(spec, file)
                }
            }
        }

        private fun shouldAttachPrecompiledBinaries(file: KtFile): Boolean {
			log.debug(">>> Entering shouldAttachPrecompiledBinaries(file={})", file)
            if (file is KtCodeFragment) {
                val contextFile = file.context?.containingFile
                return if (contextFile is KtFile) shouldAttachPrecompiledBinaries(contextFile) else false
            }

            // Support for debugging in the Kotlin compiler repository.
            // There, the 'kotlin-stdlib' comes as a source, and compiling it is non-trivial and inefficient.
			log.debug("<<< Exiting shouldAttachPrecompiledBinaries(file={})", file)
            return USE_STDLIB_BUILD_OUTPUT && file.packageFqName.startsWith(StandardNames.BUILT_INS_PACKAGE_FQ_NAME)
        }

        /**
         * Whether the [KaFirCompilerFacility] supports compilation of the given module.
         * Currently, only JVM modules are supported.
         */
        private val KaModule.isSupported: Boolean
            get() = targetPlatform.isJvm()

        private val KaModule.implementingJvmModule: KaModule?
            get() = actualizer?.actualize(this)

        private val moduleCache = HashMap<KaModule, KaModule>()

        private fun substitute(module: KaModule): KaModule {
			log.debug(">>> Entering substitute(module={})", module)
            require(module !is KaDanglingFileModule) { "Compilation of nested dangling file modules is not supported" }

            return moduleCache.computeIfAbsent(module) { module ->
                if (module.targetPlatform.isCommon()) {
			log.debug("<<< Exiting substitute(module={})", module)
                    module.implementingJvmModule ?: module
                } else {
                    module
                }
            }
        }

        /**
         * Compute chunks containing all files passed to [submit].
         *
         * The main chunk is guaranteed to be the last one in the returned [Map].
         * Other chunks generally follow the order of file submission.
         */
        fun computeChunks(): Map<KaModule, ChunkToCompile> {
			log.debug(">>> Entering computeChunks()")
            val [mainChunks, otherChunks] = submittedChunks.entries.partition { it.key.kind == ChunkKind.MAIN }
            val result = LinkedHashMap<KaModule, ChunkToCompile>()

            // Contains mappings from original modules to the modules that should be used instead.
            // The mappings are used for substituting context modules of the dependent dangling file chunks.
            // E.g., if 'common' is substituted with 'jvm', a code fragment with the 'common' context module
            // becomes a new dangling file module with the 'jvm' context.
            val moduleSubstitutions = HashMap<KaModule, KaModule>()

            // Cross-module file substitutions.
            // Used for patching context of code fragments.
            val fileSubstitutions = HashMap<KtFile, KtFile>()

            tailrec fun mapModule(originalModule: KaModule): KaModule? {
				log.debug(">>> Entering mapModule(originalModule={})", originalModule)
                if (originalModule is KaDanglingFileModule) {
				log.debug("<<< Exiting mapModule(originalModule={})", originalModule)
                    return mapModule(originalModule.contextModule)
                }
                return moduleSubstitutions[originalModule]
            }

            /**
             * Create a new multi-file dangling file module, containing copies of [files], with the specified [contextModule].
             */
            fun appendDanglingChunk(spec: ChunkSpec, files: List<KtFile>) {
				log.debug(">>> Entering appendDanglingChunk(spec={},files={})", spec, files)
                val newFiles = buildList(files.size) {
                    for (file in files) {
                        val fileCopy = createFileCopy(file, fileSubstitutions)
                        fileSubstitutions[file] = fileCopy
                        add(fileCopy)
                    }
                }

                val mainFile = if (spec.kind == ChunkKind.MAIN) {
					log.debug("<<< Exiting appendDanglingChunk(spec={},files={})", spec, files)
                    val mainFileIndex = files.indexOf(originalMainFile)
                    check(mainFileIndex >= 0) { "Main file is not submitted" }
                    newFiles[mainFileIndex]
                } else {
                    null
                }

                val contextModule = mapModule(spec.originalModule) ?: spec.effectiveModule
                val newModule = createDanglingFileModule(newFiles, contextModule)
                newFiles.forEach { it.explicitModule = newModule }

                moduleSubstitutions[spec.originalModule] = newModule

                result[newModule] = ChunkToCompile(
                    spec.kind,
                    mainFile = mainFile,
                    hasCodeFragments = newFiles.any { it is KtCodeFragment },
                    attachPrecompiledBinaries = spec.attachPrecompiledBinaries,
                    files = createFilesToCompile(newFiles)
                )
            }

            fun process(entries: List<Map.Entry<ChunkSpec, Set<KtFile>>>) {
				log.debug(">>> Entering process(entries={})", entries)
                for ([spec, files] in entries) {
                    if (spec.isDanglingChild) {
                        // Creation of the new dangling file module is explicitly requested.
                        appendDanglingChunk(spec, files.toList())
                    } else {
                        val hasCodeFragments = files.any { it is KtCodeFragment }

						log.debug("<<< Exiting process(entries={})", entries)
                        val mainFile = if (spec.kind == ChunkKind.MAIN) {
                            check(originalMainFile in files) { "Main file is not submitted" }
                            originalMainFile
                        } else {
                            null
                        }

                        moduleSubstitutions[spec.originalModule] = spec.effectiveModule

                        result[spec.effectiveModule] = ChunkToCompile(
                            kind = spec.kind,
                            mainFile = mainFile,
                            hasCodeFragments = hasCodeFragments,
                            attachPrecompiledBinaries = spec.attachPrecompiledBinaries,
                            files = createFilesToCompile(files)
                        )
                    }
                }
            }

            // The main chunk needs to be the last one
            process(otherChunks)
            process(mainChunks)

			log.debug("<<< Exiting computeChunks()")
            return result
        }

        fun createDanglingFileModule(newFiles: List<KtFile>, contextModule: KaModule): KaDanglingFileModule {
			log.debug(">>> Entering createDanglingFileModule(newFiles={},contextModule={})", newFiles, contextModule)
            val baseModule = KaDanglingFileModuleImpl(newFiles, contextModule, KaDanglingFileResolutionMode.PREFER_SELF)

            if (!contextModule.targetPlatform.isJvm()) {
			log.debug("<<< Exiting createDanglingFileModule(newFiles={},contextModule={})", newFiles, contextModule)
                return createJvmDanglingFileModule(baseModule, contextModule)
            }

            return baseModule
        }

        /**
         * Create a custom dangling file module with the substituted target platform and dependencies.
         *
         * For multiplatform modules with common and implementation parts, we can use the JVM implementation module for compiling
         * common declarations. However, in cases when there is no JVM module at all, we have to create one.
         */
        private fun createJvmDanglingFileModule(baseModule: KaDanglingFileModule, contextModule: KaModule): KaDanglingFileModule {
			log.debug(">>> Entering createJvmDanglingFileModule(baseModule={},contextModule={})", baseModule, contextModule)
            val dependentSourceModules = KotlinModuleDependentsProvider.getInstance(project)
                .getTransitiveDependents(contextModule)
                .asSequence()
                .filterIsInstance<KaSourceModule>()
                .filter { it.targetPlatform.isJvm() }
                .sortedBy { it.name }
                .toList()

			val __logStart = System.currentTimeMillis()
            val minimalJvmTarget = dependentSourceModules
                .asSequence()
                .flatMap { it.targetPlatform.componentPlatforms }
                .distinct()
                .mapNotNull { it.targetPlatformVersion as? JvmTarget }
                .sortedBy { it.majorVersion }
                .firstOrNull()
				log.info("createJvmDanglingFileModule(baseModule,contextModule)={},{}: database query executed in {} ms", baseModule, contextModule, (System.currentTimeMillis() - __logStart))

            // Check in which JVM modules the context module is used and pick the lowest JVM target,
            // so it is compatible with all usages.
            val minimalTargetPlatform = minimalJvmTarget?.let(JvmPlatforms::jvmPlatformByTargetVersion)
                ?: JvmPlatforms.defaultJvmPlatform

            val newBinaryDependencies = mergeJvmImplementationBinaryDependencies(dependentSourceModules)
            val newSourceDependencies = collectJvmImplementationSourceDependencies(contextModule)

            val newDependencies = sequenceOf(newBinaryDependencies, newSourceDependencies)
                .flatten()
                .toList()

            return object : KaDanglingFileModule by baseModule {
                override val targetPlatform: TargetPlatform
                    get() = minimalTargetPlatform

                override val directRegularDependencies: List<KaModule>
                    get() = newDependencies
            }
			log.debug("<<< Exiting createJvmDanglingFileModule(baseModule={},contextModule={})", baseModule, contextModule)
        }

        /**
         * Collect JVM counterparts of source modules on which the [contextModule] depends.
         * These would be (at least some of the) dependencies of the JVM counterpart of the [contextModule] itself.
         */
        private fun collectJvmImplementationSourceDependencies(contextModule: KaModule): Sequence<KaSourceModule> {
			log.debug(">>> Entering collectJvmImplementationSourceDependencies(contextModule={})", contextModule)
            return sequence {
                val processedModules = HashSet<KaModule>()

                val pendingModules = ArrayDeque<KaModule>()
                pendingModules.addLast(contextModule)

                while (pendingModules.isNotEmpty()) {
                    val module = pendingModules.removeLast()

                    for (dependency in module.directRegularDependencies) {
                        if (dependency is KaSourceModule && processedModules.add(dependency)) {
                            val dependencyImplementing = dependency.implementingJvmModule as? KaSourceModule
                            val dependencyEffective = dependencyImplementing ?: dependency

                            // Check for duplicates once more – we could get the implementing module through JVM dependencies
                            // and also through the common module implementation
                            if (dependencyImplementing == null || processedModules.add(dependencyEffective)) {
                                yield(dependencyEffective)

                                // Also, add source dependencies of the implementing module.
                                // Note that this adds dependencies to modules unavailable in the original context.
                                // This may lead to a classpath hell – however, not adding the dependencies can also lead to
                                // failure in code inlining.
                                pendingModules.addLast(dependencyEffective)
                            }
                        }
                    }
                }
            }
			log.debug("<<< Exiting collectJvmImplementationSourceDependencies(contextModule={})", contextModule)
        }

        /**
         * Collect common JVM binary module dependencies between all provided [dependentSourceModules].
         * The goal is to figure out what dependencies should be provided instead of the dependency to a common module.
         */
        private fun mergeJvmImplementationBinaryDependencies(dependentSourceModules: List<KaSourceModule>): Sequence<KaLibraryModule> {
			log.debug(">>> Entering mergeJvmImplementationBinaryDependencies(dependentSourceModules={})", dependentSourceModules)
            return sequence {
                val dependentModuleDependencies = dependentSourceModules
                    .map { collectJvmImplementationBinaryDependencies(it) }

                var sdkModule: KaLibraryModule? = null

                val commonBinaryDependencies = LinkedHashSet<KaLibraryModule>()
                var isFirst = true

                for (dependencySequence in dependentModuleDependencies) {
                    val dependencies = dependencySequence.toList()

                    if (sdkModule == null) {
                        // Pick the first SDK for now.
                        // In the scope of KT-77426, this should become customizable.
                        sdkModule = dependencies.firstOrNull { it.isSdk }
						log.debug("mergeJvmImplementationBinaryDependencies(dependentSourceModules={}): sdkModule → {}", dependentSourceModules, sdkModule)
                    }

                    if (isFirst) {
                        commonBinaryDependencies.addAll(dependencies)
                        isFirst = false
                    } else {
                        commonBinaryDependencies.retainAll(dependencies)
                    }
                }

                if (sdkModule != null) {
                    commonBinaryDependencies.remove(sdkModule)
                }

                yieldIfNotNull(sdkModule)
                yieldAll(commonBinaryDependencies)
            }
			log.debug("<<< Exiting mergeJvmImplementationBinaryDependencies(dependentSourceModules={})", dependentSourceModules)
        }

        /**
         * Collect JVM binary module dependencies of the given [contextModule], including transitive dependencies.
         */
        private fun collectJvmImplementationBinaryDependencies(contextModule: KaModule): Sequence<KaLibraryModule> {
			log.debug(">>> Entering collectJvmImplementationBinaryDependencies(contextModule={})", contextModule)
            return sequence {
                val processedModules = HashSet<KaModule>()

                val pendingModules = ArrayDeque<KaModule>()
                pendingModules.addLast(contextModule)

                while (pendingModules.isNotEmpty()) {
                    val module = pendingModules.removeLast()
                    for (dependency in module.directRegularDependencies) {
                        if (!processedModules.add(dependency)) {
                            continue
                        }

                        if (dependency is KaLibraryModule) {
                            if (dependency.targetPlatform.isJvm()) {
                                yield(dependency)
                            }
                        } else {
                            pendingModules.addLast(dependency)
                        }
                    }
                }
            }
			log.debug("<<< Exiting collectJvmImplementationBinaryDependencies(contextModule={})", contextModule)
        }

        private fun createFilesToCompile(files: Collection<KtFile>): List<FileToCompile> {
			log.debug(">>> Entering createFilesToCompile(files={})", files)
            return buildList {
                for (file in files) {
                    val firFile = if (file == originalMainFile) originalMainFirFile else getFullyResolvedFirFile(file)
                    add(FileToCompile(file, firFile))
                }

                // Code fragments must go after all context files so the backend works correctly
                sortBy { it.ktFile is KtCodeFragment }
            }
			log.debug("<<< Exiting createFilesToCompile(files={})", files)
        }

        /**
         * Creates a copy of the [file].
         *
         * For code fragments, the context is substituted using [fileSubstitutions].
         * File content in substitution key-value pairs must be identical.
         */
        private fun createFileCopy(file: KtFile, fileSubstitutions: Map<KtFile, KtFile>): KtFile {
			log.debug(">>> Entering createFileCopy(file={},fileSubstitutions={})", file, fileSubstitutions)
            val newName = file.name
            val newText = file.text

            if (file is KtCodeFragment) {
                val newContext = substituteContext(file.context, fileSubstitutions)

                return when (file) {
                    is KtExpressionCodeFragment -> KtExpressionCodeFragment(project, newName, newText, file.importsToString(), newContext)
                    is KtBlockCodeFragment -> KtBlockCodeFragment(project, newName, newText, file.importsToString(), newContext)
                    is KtTypeCodeFragment -> KtTypeCodeFragment(project, newName, newText, newContext)
                    else -> error("Unsupported code fragment type: " + file.javaClass.name)
                }
				log.debug(">>> Entering getFullyResolvedFirFile(file={})", file)
				log.debug("<<< Exiting getFullyResolvedFirFile(file={})", file)
            }

			log.debug("<<< Exiting createFileCopy(file={},fileSubstitutions={})", file, fileSubstitutions)
            return KtPsiFactory(project).createPhysicalFile(newName, newText)
        }

        private fun substituteContext(context: PsiElement?, fileSubstitutions: Map<KtFile, KtFile>): PsiElement? {
			log.debug(">>> Entering substituteContext(context={},fileSubstitutions={})", context, fileSubstitutions)
            val containingFile = context?.containingFile ?: return context
            val substitutedFile = fileSubstitutions[containingFile] ?: return context
			log.debug("<<< Exiting substituteContext(context={},fileSubstitutions={})", context, fileSubstitutions)
            return PsiTreeUtil.findSameElementInCopy(context, substitutedFile)
        }
    }

    private fun runJvmIrCodeGen(
        chunk: ChunkToCompile,
        fir2IrResult: Fir2IrActualizedResult,
        configuration: CompilerConfiguration,
        options: KaBaseCompilationOptions,
        codeFragmentMappings: CodeFragmentMappings?,
        codegenFactory: JvmIrCodegenFactory,
        generateClassFilter: GenerationState.GenerateClassFilter,
        diagnosticsCollector: BaseDiagnosticsCollector,
        compiledCodeProvider: CompiledCodeProvider,
    ): KaCompilationResult {
		log.debug(">>> Entering runJvmIrCodeGen(chunk={},fir2IrResult={},configuration={},options={},codeFragmentMappings=<redacted>,codegenFactory={},generateClassFilter={},diagnosticsCollector={},compiledCodeProvider={})", chunk, fir2IrResult, configuration, options, codegenFactory, generateClassFilter, diagnosticsCollector, compiledCodeProvider)
        val matchingClassNames = mutableSetOf<String>()

        val classBuilderFactory = KaClassBuilderFactory.create(
            delegateFactory = if (options.jvmOutputAsmListing) ClassBuilderFactories.TEST else ClassBuilderFactories.BINARIES,
            compiledClassHandler = { file, className ->
                options.compiledClassHandler?.handleClassDefinition(file, className)

                // Synthetic classes often don't have a source element attached, so judging whether the class should stay is hard
                if (chunk.mainFile == null || file == chunk.mainFile) {
					log.debug("runJvmIrCodeGen(chunk={},fir2IrResult={},configuration={},options={},codeFragmentMappings=<redacted>,codegenFactory={},generateClassFilter={},diagnosticsCollector={},compiledCodeProvider={}): compiledClassHandler → {}", chunk, fir2IrResult, configuration, options, codegenFactory, generateClassFilter, diagnosticsCollector, compiledCodeProvider, compiledClassHandler)
					log.debug("runJvmIrCodeGen(chunk={},fir2IrResult={},configuration={},options={},codeFragmentMappings=<redacted>,codegenFactory={},generateClassFilter={},diagnosticsCollector={},compiledCodeProvider={}): delegateFactory → {}", chunk, fir2IrResult, configuration, options, codegenFactory, generateClassFilter, diagnosticsCollector, compiledCodeProvider, delegateFactory)
                    // If any nested class matches the filter, the outer class should also match it.
                    // We can meet false positives here: it's OK as it's better than to filter out a required class by a mistake.
                    val topLevelClassName = className.substringBefore('$')
                    matchingClassNames.add(topLevelClassName)
                }
            }
        )

        val generationState = GenerationState(
            project,
            fir2IrResult.irModuleFragment.descriptor,
            configuration,
            classBuilderFactory,
            generateDeclaredClassFilter = generateClassFilter,
            jvmBackendClassResolver = FirJvmBackendClassResolver(fir2IrResult.components),
            diagnosticReporter = diagnosticsCollector,
            compiledCodeProvider = compiledCodeProvider
        )
		log.debug("runJvmIrCodeGen(chunk={},fir2IrResult={},configuration={},options={},codeFragmentMappings=<redacted>,codegenFactory={},generateClassFilter={},diagnosticsCollector={},compiledCodeProvider={}): generateDeclaredClassFilter → {}", chunk, fir2IrResult, configuration, options, codegenFactory, generateClassFilter, diagnosticsCollector, compiledCodeProvider, generateDeclaredClassFilter)
		log.debug("runJvmIrCodeGen(chunk={},fir2IrResult={},configuration={},options={},codeFragmentMappings=<redacted>,codegenFactory={},generateClassFilter={},diagnosticsCollector={},compiledCodeProvider={}): diagnosticReporter → {}", chunk, fir2IrResult, configuration, options, codegenFactory, generateClassFilter, diagnosticsCollector, compiledCodeProvider, diagnosticReporter)
		log.debug("runJvmIrCodeGen(chunk={},fir2IrResult={},configuration={},options={},codeFragmentMappings=<redacted>,codegenFactory={},generateClassFilter={},diagnosticsCollector={},compiledCodeProvider={}): jvmBackendClassResolver → {}", chunk, fir2IrResult, configuration, options, codegenFactory, generateClassFilter, diagnosticsCollector, compiledCodeProvider, jvmBackendClassResolver)

        ProgressManager.checkCanceled()

        val backendInput = JvmIrCodegenFactory.BackendInput(
            fir2IrResult.irModuleFragment,
            fir2IrResult.pluginContext.irBuiltIns,
            fir2IrResult.symbolTable,
            fir2IrResult.components.irProviders,
            CompilerFacilityJvmDebuggerExtensions(),
            FirJvmBackendExtension(fir2IrResult.components, null),
            fir2IrResult.pluginContext,
        )
        codegenFactory.generateModule(generationState, backendInput)

        fun isMatchingRelativeClassPath(path: String): Boolean {
			log.debug(">>> Entering isMatchingRelativeClassPath(path={})", path)
            val className = path.takeIf { it.endsWith(".class", ignoreCase = true) }?.dropLast(".class".length) ?: return false
			log.debug("<<< Exiting isMatchingRelativeClassPath(path={})", path)
            return className in matchingClassNames || matchingClassNames.any { className.startsWith("$it$") }
        }

        // Generate class filter makes the backend skip class bodies, but classes are still generated.
        // Here we filter the unnecessary output.
        val compiledFiles = generationState.factory.asList()
            .filter { isMatchingRelativeClassPath(it.relativePath) }
            .map(::KaBaseCompiledFileForOutputFile)

        val capturedValues = buildList {
            if (codeFragmentMappings != null) {
                addAll(codeFragmentMappings.capturedValues)
            }
            for ([_, _, descriptor] in generationState.newFragmentCaptureParameters) {
                if (descriptor is IrBasedDeclarationDescriptor<*>) {
                    addIfNotNull(computeAdditionalCodeFragmentMapping(descriptor))
                }
            }
        }

        require(compiledFiles.isNotEmpty()) { "Compilation produced no matching output files" }
        return KaCompilationResult.Success(
            compiledFiles,
            capturedValues,
            canBeCached = codeFragmentMappings?.reifiedTypeParametersMapping.isNullOrEmpty()
		log.debug("<<< Exiting runJvmIrCodeGen(chunk={},fir2IrResult={},configuration={},options={},codeFragmentMappings=<redacted>,codegenFactory={},generateClassFilter={},diagnosticsCollector={},compiledCodeProvider={})", chunk, fir2IrResult, configuration, options, codegenFactory, generateClassFilter, diagnosticsCollector, compiledCodeProvider)
        )
    }

    private fun getIrGenerationExtensions(module: KaModule): List<IrGenerationExtension> {
		log.debug(">>> Entering getIrGenerationExtensions(module={})", module)
        val projectExtensions = project.extensionArea
            .getExtensionPoint<IrGenerationExtension>(IrGenerationExtension.name)
            .extensionList

        val unwrappedModule = module.baseContextModuleOrSelf
        if (unwrappedModule !is KaSourceModule) {
            return projectExtensions
        }

        val moduleExtensions = KotlinCompilerPluginsProvider.getInstance(project)
            ?.getRegisteredExtensions(unwrappedModule, IrGenerationExtension)
            .orEmpty()

		log.debug("<<< Exiting getIrGenerationExtensions(module={})", module)
        return moduleExtensions + projectExtensions
    }

    private fun compileChunk(
        module: KaModule,
        chunk: ChunkToCompile,
        options: KaBaseCompilationOptions,
        codeFragmentMappings: CodeFragmentMappings?,
        generateClassFilter: GenerationState.GenerateClassFilter,
        compiledCodeProvider: CompiledCodeProvider,
        contextDeclarationCache: CodeFragmentContextDeclarationCache?,
        disabledIrExtensions: List<Class<out IrGenerationExtension>>,
    ): KaCompilationResult {
		log.debug(">>> Entering compileChunk(module={},chunk={},options={},codeFragmentMappings=<redacted>,generateClassFilter={},compiledCodeProvider={},contextDeclarationCache={},disabledIrExtensions={})", module, chunk, options, generateClassFilter, compiledCodeProvider, contextDeclarationCache, disabledIrExtensions)
        val session = resolutionFacade.sessionProvider.getResolvableSession(module)
        val configuration = options.configuration.copy().apply {
            put(CommonConfigurationKeys.USE_FIR, true)
            put(CommonConfigurationKeys.LANGUAGE_VERSION_SETTINGS, session.languageVersionSettings)
        }

        val baseFir2IrExtensions = JvmFir2IrExtensions()

        val fir2IrExtensions = when {
            codeFragmentMappings != null && chunk.mainFile != null -> {
                val injectedValueProvider = InjectedSymbolProvider(codeFragmentMappings, chunk.mainFile)
                CodeFragmentFir2IrExtensions(
                    baseFir2IrExtensions,
                    injectedValueProvider,
                    codeFragmentMappings.inlineLambdaParametersMapping
                )
            }
            chunk.kind == ChunkKind.CONTEXT -> {
                CodeFragmentContextFir2IrExtensions(baseFir2IrExtensions, contextDeclarationCache)
            }
            else -> baseFir2IrExtensions
        }

        val diagnosticsCollector = DiagnosticsCollectorImpl()

        val commonMemberStorage = contextDeclarationCache?.customCommonMemberStorage ?: Fir2IrCommonMemberStorage()

        val irGeneratorExtensions = getIrGenerationExtensions(module).filter { !disabledIrExtensions.contains(it.javaClass) }

        val fir2IrResult = runFir2Ir(
            session = session,
            firFiles = chunk.files.map { it.firFile },
            fir2IrExtensions = fir2IrExtensions,
            diagnosticReporter = diagnosticsCollector,
            effectiveConfiguration = configuration,
            irGeneratorExtensions = irGeneratorExtensions,
            commonMemberStorage = commonMemberStorage
        )
		log.debug("compileChunk(module={},chunk={},options={},codeFragmentMappings=<redacted>,generateClassFilter={},compiledCodeProvider={},contextDeclarationCache={},disabledIrExtensions={}): firFiles → {}", module, chunk, options, generateClassFilter, compiledCodeProvider, contextDeclarationCache, disabledIrExtensions, firFiles)
		log.debug("compileChunk(module={},chunk={},options={},codeFragmentMappings=<redacted>,generateClassFilter={},compiledCodeProvider={},contextDeclarationCache={},disabledIrExtensions={}): effectiveConfiguration → {}", module, chunk, options, generateClassFilter, compiledCodeProvider, contextDeclarationCache, disabledIrExtensions, effectiveConfiguration)
		log.debug("compileChunk(module={},chunk={},options={},codeFragmentMappings=<redacted>,generateClassFilter={},compiledCodeProvider={},contextDeclarationCache={},disabledIrExtensions={}): diagnosticReporter → {}", module, chunk, options, generateClassFilter, compiledCodeProvider, contextDeclarationCache, disabledIrExtensions, diagnosticReporter)

        val convertedMapping = codeFragmentMappings?.reifiedTypeParametersMapping.orEmpty().entries.associate { [firTypeParam, coneType] ->
            val irTypeParam = fir2IrResult.components.classifierStorage.getIrTypeParameterSymbol(firTypeParam, ConversionTypeOrigin.DEFAULT)
            irTypeParam to with(fir2IrResult.components) { coneType.toIrType() }
        }

        if (diagnosticsCollector.hasErrors) {
            val errors = computeErrors(diagnosticsCollector.diagnostics.filterIsInstance<KtDiagnosticWithSource>(), options.allowedErrorFilter)
            if (errors.isNotEmpty()) {
                return KaCompilationResult.Failure(errors)
            }
        }

        val evaluatorData = when (chunk.kind) {
            ChunkKind.MAIN if codeFragmentMappings != null -> {
                val irFile = fir2IrResult.irModuleFragment.files.single { (it.fileEntry as? PsiIrFileEntry)?.psiFile is KtCodeFragment }
                val irClass = irFile.declarations.single { it is IrClass && it.metadata is FirMetadataSource.CodeFragment } as IrClass
                val irFunction = irClass.declarations.single { it is IrFunction && it !is IrConstructor } as IrFunction

                val localDeclarationsData = contextDeclarationCache?.localDeclarationsData
                    ?: JvmBackendContext.SharedLocalDeclarationsData()

                JvmEvaluatorData(
                    localDeclarationsData = localDeclarationsData,
                    evaluatorGeneratedFunction = irFunction,
                    capturedTypeParametersMapping = convertedMapping
                )
            }
            ChunkKind.CONTEXT -> {
                JvmEvaluatorData(
                    localDeclarationsData = JvmBackendContext.SharedLocalDeclarationsData(),
                    evaluatorGeneratedFunction = null,
                    capturedTypeParametersMapping = convertedMapping
                )
            }
            else -> null
        }

        val codegenFactory = createJvmIrCodegenFactory(configuration, evaluatorData)

        val result = runJvmIrCodeGen(
            chunk,
            fir2IrResult,
            configuration,
            options,
            codeFragmentMappings,
            codegenFactory,
            generateClassFilter,
            diagnosticsCollector,
            compiledCodeProvider
        )

        if (diagnosticsCollector.hasErrors) {
            val errors = computeErrors(diagnosticsCollector.diagnostics.filterIsInstance<KtDiagnosticWithSource>(), options.allowedErrorFilter)
            if (errors.isNotEmpty()) {
                return KaCompilationResult.Failure(errors)
            }
        }

        if (chunk.kind == ChunkKind.CONTEXT) {
            contextDeclarationCache?.initialize(commonMemberStorage, evaluatorData)
        }

		log.debug("<<< Exiting compileChunk(module={},chunk={},options={},codeFragmentMappings=<redacted>,generateClassFilter={},compiledCodeProvider={},contextDeclarationCache={},disabledIrExtensions={})", module, chunk, options, generateClassFilter, compiledCodeProvider, contextDeclarationCache, disabledIrExtensions)
        return result
    }

    private fun runFir2Ir(
        session: LLFirSession,
        firFiles: List<FirFile>,
        fir2IrExtensions: Fir2IrExtensions,
        diagnosticReporter: BaseDiagnosticsCollector,
        effectiveConfiguration: CompilerConfiguration,
        irGeneratorExtensions: List<IrGenerationExtension>,
        commonMemberStorage: Fir2IrCommonMemberStorage
    ): Fir2IrActualizedResult {
		log.debug(">>> Entering runFir2Ir(session={},firFiles={},fir2IrExtensions={},diagnosticReporter={},effectiveConfiguration={},irGeneratorExtensions={},commonMemberStorage={})", session, firFiles, fir2IrExtensions, diagnosticReporter, effectiveConfiguration, irGeneratorExtensions, commonMemberStorage)
        val fir2IrConfiguration =
            Fir2IrConfiguration.forAnalysisApi(effectiveConfiguration, session.languageVersionSettings, diagnosticReporter)
        val frontendOutput = AllModulesFrontendOutput(listOf(SingleModuleFrontendOutput(session, session.getScopeSession(), firFiles)))
        val singleOutput = frontendOutput.outputs.size == 1
        check(singleOutput) { "Single output invariant is used in the lambda below" }

        return frontendOutput.convertToIrAndActualize(
            fir2IrExtensions = fir2IrExtensions,
            fir2IrConfiguration = fir2IrConfiguration,
            irGeneratorExtensions = irGeneratorExtensions,
            irMangler = JvmIrMangler,
            visibilityConverter = FirJvmVisibilityConverter,
            kotlinBuiltIns = DefaultBuiltIns.Instance,
            typeSystemContextProvider = ::JvmIrTypeSystemContext,
            createSpecialAnnotationsProvider = ::JvmIrSpecialAnnotationSymbolProvider,
            extraActualDeclarationExtractorsInitializer = {
                error(
                    "extraActualDeclarationExtractorsInitializer should never be called, because outputs is a list of a single element. " +
                            "Output is single => " +
                            "dependentIrFragments will always be empty => " +
                            "IrActualizer will never be called => " +
                            "extraActualDeclarationExtractorsInitializer will never be called"
                )
            },
            commonMemberStorage = commonMemberStorage
		log.debug("<<< Exiting runFir2Ir(session={},firFiles={},fir2IrExtensions={},diagnosticReporter={},effectiveConfiguration={},irGeneratorExtensions={},commonMemberStorage={})", session, firFiles, fir2IrExtensions, diagnosticReporter, effectiveConfiguration, irGeneratorExtensions, commonMemberStorage)
        )
    }

    @OptIn(UnsafeDuringIrConstructionAPI::class)
    private fun computeAdditionalCodeFragmentMapping(descriptor: IrBasedDeclarationDescriptor<*>): KaCodeFragmentCapturedValue? {
		log.debug(">>> Entering computeAdditionalCodeFragmentMapping(descriptor={})", descriptor)
        val owner = descriptor.owner

        if (descriptor is IrBasedReceiverParameterDescriptor && owner is IrValueParameter) {
            val receiverClass = (owner.type as? IrSimpleType)?.classifier as? IrClassSymbol
            val receiverClassId = receiverClass?.owner?.classId

            val parent = owner.parent
            if (receiverClassId != null && parent is IrFunction) {
                when (owner.kind) {
                    IrParameterKind.DispatchReceiver -> {
                        return KaCodeFragmentCapturedValue.ContainingClass(
                            receiverClassId,
                            isCrossingInlineBounds = true,
                            depthRelativeToCurrentFrame = 0
                        )
                    }
                    IrParameterKind.Context -> {
                        val contextParameterIndex = parent.parameters
                            .subList(0, owner.indexInParameters)
                            .count { it.kind == IrParameterKind.Context }
                        val labelName = receiverClassId.shortClassName
                        return KaCodeFragmentCapturedValue.ContextReceiver(
                            contextParameterIndex,
                            labelName,
                            isCrossingInlineBounds = true,
                            depthRelativeToCurrentFrame = 0
                        )
                    }
                    IrParameterKind.ExtensionReceiver -> {
                        return KaCodeFragmentCapturedValue.ExtensionReceiver(
                            parent.name.asString(),
                            isCrossingInlineBounds = true,
                            depthRelativeToCurrentFrame = 0
                        )
                    }
                    IrParameterKind.Regular -> {}
                }
            }
        }

        if (descriptor is IrBasedVariableDescriptor && owner is IrVariable) {
            val name = owner.name
            val isMutated = false // TODO capture the usage somehow

            if (owner.origin == IrDeclarationOrigin.PROPERTY_DELEGATE) {
                return KaCodeFragmentCapturedValue.LocalDelegate(
                    name,
                    isMutated,
                    isCrossingInlineBounds = true,
                    depthRelativeToCurrentFrame = 0
                )
            }

            return KaCodeFragmentCapturedValue.Local(name, isMutated, isCrossingInlineBounds = true, depthRelativeToCurrentFrame = 0)
        }

        if (descriptor is IrBasedValueParameterDescriptor && owner is IrValueParameter) {
            val name = owner.name
		log.debug("<<< Exiting computeAdditionalCodeFragmentMapping(descriptor={})", descriptor)
            return KaCodeFragmentCapturedValue.Local(name, isMutated = false, isCrossingInlineBounds = true, depthRelativeToCurrentFrame = 0)
        }

        return null
    }

    private fun getFullyResolvedFirFile(file: KtFile): FirFile {
		log.debug(">>> Entering getFullyResolvedFirFile(file={})", file)
        val firFile = file.getOrBuildFirFile(resolutionFacade)
        firFile.lazyResolveToPhaseRecursively(FirResolvePhase.BODY_RESOLVE)
		log.debug("<<< Exiting getFullyResolvedFirFile(file={})", file)
        return firFile
    }

    private fun computeErrors(
        diagnostics: Collection<KtDiagnostic>,
        allowedErrorFilter: (KaDiagnostic) -> Boolean,
    ): List<KaDiagnostic> {
        return buildList {
            for (diagnostic in diagnostics) {
                if (diagnostic.severity == Severity.ERROR) {
                    val ktDiagnostic = when (diagnostic) {
                        is KtPsiDiagnostic -> diagnostic.asKaDiagnostic()
                        else -> {
                            val message = diagnostic.renderMessage()
                            KaNonBoundToPsiErrorDiagnostic(diagnostic.factoryName, message, analysisSession.token)
                        }
                    }
                    if (!allowedErrorFilter(ktDiagnostic)) {
                        add(ktDiagnostic)
                    }
                }
            }
        }
    }


    /**
     * @property capturedValues The list captured values.
     * Contains additional data required by the debugger in order to evaluate input parameters of evaluator-generated method.
     *
     * @property capturedFiles The list of files captured by the given code fragment or lambdas from [inlineLambdaParametersMapping]
     *
     * @property injectedValues The list captured values.
     * Contains all data required by FIR2IR conversion of captured values access.
     *
     * @property conversionData The data required for FIR2IR conversion of evaluator-generated class declaration.
     *
     * @property reifiedTypeParametersMapping The mapping of captured reified type parameters to theirs arguments.
     * Extracted from the execution stack via debugger extension point.
     *
     * @property inlineLambdaParametersMapping The mapping of inline lambda parameters to theirs arguments.
     * Extracted from the execution stack via debugger extension point.
     *
     * @property selfSymbols The set of symbols which declarations are located inside the given code fragment or inside lambdas presented in
     * [inlineLambdaParametersMapping]
     */
    private class CodeFragmentMappings(
        val capturedValues: List<KaCodeFragmentCapturedValue>,
        val capturedFiles: List<KtFile>,
        val injectedValues: List<InjectedValue>,
        val conversionData: CodeFragmentConversionData,
        val reifiedTypeParametersMapping: Map<FirTypeParameterSymbol, ConeKotlinType>,
        val inlineLambdaParametersMapping: Map<FirValueParameterSymbol, FirExpression>,
        val selfSymbols: Set<FirBasedSymbol<*>>,
    )

    @OptIn(LLFirInternals::class)
    private fun computeCodeFragmentMappings(
        mainFirFile: FirFile,
        resolutionFacade: LLResolutionFacade,
        codeFragmentClassName: String?,
        codeFragmentMethodName: String?,
        reifiedTypeParametersMapping: Map<FirTypeParameterSymbol, ConeKotlinType>,
        inlineLambdaParametersMapping: Map<FirValueParameterSymbol, InlineLambdaArgument>,
    ): CodeFragmentMappings {
        val codeFragment = mainFirFile.codeFragment

        val capturedData = CodeFragmentCapturedValueAnalyzer.analyze(resolutionFacade, codeFragment, inlineLambdaParametersMapping)

        val capturedSymbols = capturedData.symbols
        val capturedValues = capturedSymbols.map { it.value }
        val injectedValues = capturedSymbols.map { InjectedValue(it.symbol, it.typeRef, it.value.isMutated) }

        val conversionData = CodeFragmentConversionData(
            classId = ClassId(FqName.ROOT, Name.identifier(codeFragmentClassName ?: "CodeFragment")),
            methodName = Name.identifier(codeFragmentMethodName ?: "run"),
            injectedValues
        )

		log.debug("<<< Exiting computeCodeFragmentMappings(mainFirFile={},resolutionFacade={},codeFragmentClassName=<redacted>,codeFragmentMethodName={},reifiedTypeParametersMapping=<redacted>,inlineLambdaParametersMapping=<redacted>)", mainFirFile, resolutionFacade, codeFragmentMethodName)
        return CodeFragmentMappings(
            capturedValues,
            capturedData.files,
            injectedValues,
            conversionData,
            reifiedTypeParametersMapping,
            inlineLambdaParametersMapping.mapValues { it.value.expr },
            capturedData.selfSymbols
        )
    }

    private class InjectedSymbolProvider(
        codeFragmentMappings: CodeFragmentMappings,
        private val mainKtFile: KtFile,
    ) {
        val conversionData: CodeFragmentConversionData = codeFragmentMappings.conversionData

        private val injectedValueMapping: Map<CodeFragmentCapturedId, InjectedValue> =
            codeFragmentMappings.injectedValues.associateBy { CodeFragmentCapturedId(it.symbol) }

        fun invoke(calleeReference: FirReference, conversionScope: Fir2IrConversionScope): InjectedValue? {
			log.debug(">>> Entering invoke(calleeReference={},conversionScope={})", calleeReference, conversionScope)
            val irFile = conversionScope.containingFileIfAny()
            val psiFile = (irFile?.fileEntry as? PsiIrFileEntry)?.psiFile

            if (psiFile != mainKtFile) {
                return null
            }

            val id = when (calleeReference) {
                is FirThisReference -> when (val boundSymbol = calleeReference.boundSymbol) {
                    is FirClassSymbol -> CodeFragmentCapturedId(boundSymbol)
                    is FirReceiverParameterSymbol -> CodeFragmentCapturedId(boundSymbol)
                    is FirTypeParameterSymbol, is FirTypeAliasSymbol -> errorWithFirSpecificEntries(
                        message = "Unexpected FirThisOwnerSymbol ${calleeReference::class.simpleName}", fir = boundSymbol.fir
                    )
					log.debug("invoke(calleeReference={},conversionScope={}): message → {}", calleeReference, conversionScope, message)
                    null -> null
                }
                else -> calleeReference.toResolvedSymbol<FirBasedSymbol<*>>()?.let { CodeFragmentCapturedId(it) }
            }
			log.debug("<<< Exiting invoke(calleeReference={},conversionScope={})", calleeReference, conversionScope)
            return injectedValueMapping[id]
        }
    }

    private class CompilerFacilityJvmDebuggerExtensions : JvmDebuggerExtensions {
        /**
         * This method is used from `org.jetbrains.kotlin.backend.jvm.lower.SpecialAccessLowering.visitCall`
         * (via generateReflectiveAccessForGetter) and it is called for the private access member lowered to the getter/setter call.
         * If a private property has no getter/setter (the typical situation for simple private properties without explicitly defined
         * getter/setter), then this method is not used at all. Instead,
         * `org.jetbrains.kotlin.backend.jvm.lower.SpecialAccessLowering.visitGetField` (or visitSetField) generates the access without
         * asking.
         */
        override fun isAccessorWithExplicitImplementation(accessor: IrSimpleFunction): Boolean {
			log.debug(">>> Entering isAccessorWithExplicitImplementation(accessor={})", accessor)
            if (accessor is AbstractFir2IrLazyDeclaration<*>) {
                val fir = accessor.fir
                if (fir is FirFunction && fir.hasBody) {
                    return true
                }
            }
			log.debug("<<< Exiting isAccessorWithExplicitImplementation(accessor={})", accessor)
            return false
        }
    }

    /**
     * Extensions for the code fragment context transformation.
     * Collects all local declarations of the context file to feed the code fragment transformer later.
     */
    private class CodeFragmentContextFir2IrExtensions(
        delegate: Fir2IrExtensions,
        private val contextDeclarationCache: CodeFragmentContextDeclarationCache?,
    ) : Fir2IrExtensions by delegate {
        override fun preserveLocalScope(symbol: IrSymbol, cache: Fir2IrScopeCache) {
			log.debug(">>> Entering preserveLocalScope(symbol={},cache={})", symbol, cache)
            contextDeclarationCache?.registerLocalScope(symbol, cache)
			log.debug("<<< Exiting preserveLocalScope(symbol={},cache={})", symbol, cache)
        }
    }

    /**
     * Extensions for code fragment transformation.
     * This replaces captured value calls with injected parameter calls of the code fragment.
     */
    private class CodeFragmentFir2IrExtensions(
        delegate: Fir2IrExtensions,
        private val injectedValueProvider: InjectedSymbolProvider?,
        private val inlineLambdaParametersMapping: Map<FirValueParameterSymbol, FirExpression>,
    ) : Fir2IrExtensions by delegate {
        override fun findInjectedValue(calleeReference: FirReference, conversionScope: Fir2IrConversionScope): InjectedValue? {
			log.debug(">>> Entering findInjectedValue(calleeReference={},conversionScope={})", calleeReference, conversionScope)
			log.debug("<<< Exiting findInjectedValue(calleeReference={},conversionScope={})", calleeReference, conversionScope)
            return injectedValueProvider?.invoke(calleeReference, conversionScope)
        }

        override fun codeFragmentConversionData(fragment: FirCodeFragment): CodeFragmentConversionData {
			log.debug(">>> Entering codeFragmentConversionData(fragment={})", fragment)
			log.debug("<<< Exiting codeFragmentConversionData(fragment={})", fragment)
            return injectedValueProvider?.conversionData ?: errorWithFirSpecificEntries("Conversion data is not provided", fir = fragment)
        }

        override fun findInjectedInlineLambdaArgument(parameter: FirValueParameterSymbol): FirExpression? {
			log.debug(">>> Entering findInjectedInlineLambdaArgument(parameter={})", parameter)
			log.debug("<<< Exiting findInjectedInlineLambdaArgument(parameter={})", parameter)
            return inlineLambdaParametersMapping[parameter]
        }

    }

    private class SelectedFilesGenerateClassFilter(
        private val files: List<KtFile>,
        private val inlinedClasses: Set<KtClassOrObject>
    ) : GenerationState.GenerateClassFilter() {
        private val filesWithInlinedClasses = inlinedClasses.mapTo(mutableSetOf()) { it.containingKtFile }

        override fun shouldGeneratePackagePart(ktFile: KtFile): Boolean {
			log.debug(">>> Entering shouldGeneratePackagePart(ktFile={})", ktFile)
			log.debug("<<< Exiting shouldGeneratePackagePart(ktFile={})", ktFile)
            return ktFile in files || ktFile in filesWithInlinedClasses
        }

        override fun shouldGenerateClass(processingClassOrObject: KtClassOrObject): Boolean {
			log.debug(">>> Entering shouldGenerateClass(processingClassOrObject={})", processingClassOrObject)
			log.debug("<<< Exiting shouldGenerateClass(processingClassOrObject={})", processingClassOrObject)
            return processingClassOrObject.containingKtFile in files ||
                    processingClassOrObject is KtObjectDeclaration && processingClassOrObject in inlinedClasses
        }
    }

    private fun createJvmIrCodegenFactory(configuration: CompilerConfiguration, evaluatorData: JvmEvaluatorData?): JvmIrCodegenFactory {
		log.debug(">>> Entering createJvmIrCodegenFactory(configuration={},evaluatorData={})", configuration, evaluatorData)
        val ideCodegenSettings = JvmIrCodegenFactory.IdeCodegenSettings(
            shouldStubAndNotLinkUnboundSymbols = true,

            // Compilation state acts as an in-out container for captured type parameter and local function mappings
            evaluatorData = evaluatorData
        )
		log.debug("createJvmIrCodegenFactory(configuration={},evaluatorData={}): shouldStubAndNotLinkUnboundSymbols → {}", configuration, evaluatorData, shouldStubAndNotLinkUnboundSymbols)

		log.debug("<<< Exiting createJvmIrCodegenFactory(configuration={},evaluatorData={})", configuration, evaluatorData)
        return JvmIrCodegenFactory(
            configuration,
            ideCodegenSettings = ideCodegenSettings,
        )
    }
}

private fun createPlatformActualizer(customActualizer: KaCompilerFacilityModuleActualizer?): LLPlatformActualizer {
	log.debug(">>> Entering createPlatformActualizer(customActualizer={})", customActualizer)
    val platformKind = ImplementationPlatformKind.JVM

    if (customActualizer != null) {
        return LLPlatformActualizer { module ->
            val actualModule = customActualizer.actualize(module, KaCompilationTarget.JVM)
            if (actualModule != null) {
                val actualPlatform = actualModule.targetPlatform
				log.debug("<<< Exiting createPlatformActualizer(customActualizer={})", customActualizer)
                val actualPlatformKind = ImplementationPlatformKind.fromTargetPlatform(actualPlatform)
                check(actualPlatformKind == platformKind) {
                    "Expected platform kind $platformKind, got $actualPlatformKind from the platform $actualPlatform"
                }
            }
            actualModule
        }
    }

    return LLKindBasedPlatformActualizer(platformKind)
}

private class KaFirDependencyCompiledCodeProvider(val cache: Map<String, ByteArray>) : CompiledCodeProvider {
    override fun getClassBytes(className: String): ByteArray? {
		log.debug("<<< Exiting getClassBytes(className=<redacted>)")
        return cache[className]
    }
}

private class KaFirDelegatingCompiledCodeProvider(private val delegates: List<CompiledCodeProvider>) : CompiledCodeProvider {
    override fun getClassBytes(className: String): ByteArray? {
        return delegates.firstNotNullOfOrNull { it.getClassBytes(className) }
    }
}

private class KaFirDirectoryBasedCompiledCodeProvider(private val outputDirectory: VirtualFile) : CompiledCodeProvider {
    override fun getClassBytes(className: String): ByteArray? {
        return outputDirectory.findFile("$className.class")?.contentsToByteArray(false)
    }
}

private class SyntaxErrorReportingVisitor(
    private val useSiteSession: FirSession,
    private val diagnosticConverter: (KtPsiDiagnostic) -> KaDiagnosticWithPsi<*>
) : KtTreeVisitorVoid() {
    private val collectedDiagnostics = mutableListOf<KaDiagnostic>()

    val diagnostics: List<KaDiagnostic>
        get() = Collections.unmodifiableList(collectedDiagnostics)

    override fun visitErrorElement(element: PsiErrorElement) {
		log.debug(">>> Entering visitErrorElement(element={})", element)
        collectedDiagnostics += ConeSyntaxDiagnostic(element.errorDescription)
            .toFirDiagnostics(useSiteSession, KtRealPsiSourceElement(element), callOrAssignmentSource = null)
            .map { diagnosticConverter(it as KtPsiDiagnostic) }

        super.visitErrorElement(element)
		log.debug("<<< Exiting visitErrorElement(element={})", element)
    }
}
