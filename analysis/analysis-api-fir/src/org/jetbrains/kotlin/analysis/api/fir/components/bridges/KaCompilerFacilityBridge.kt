/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.components.bridges

import org.jetbrains.kotlin.analysis.api.components.*
import org.jetbrains.kotlin.analysis.api.fir.KaFirSession
import org.jetbrains.kotlin.analysis.api.impl.base.components.KaBaseSessionComponent
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.analysis.api.compilation.KaCodeCompilationException as KaNewCodeCompilationException
import org.jetbrains.kotlin.analysis.api.compilation.KaCompilationResult as KaNewCompilationResult
import org.jetbrains.kotlin.analysis.api.compilation.compile as compileEndpoint
import org.jetbrains.kotlin.analysis.api.compilation.createCompilationOptions as createCompilationOptionsEndpoint
import org.jetbrains.kotlin.analysis.api.compilation.modify as modifyEndpoint
import org.slf4j.LoggerFactory

/**
 * Routes the legacy [KaCompilerFacility] surface through the new public `context(session: KaSession)`
 * `org.jetbrains.kotlin.analysis.api.compilation` endpoints, which in turn reach the
 * [org.jetbrains.kotlin.analysis.api.internals.KaInternalsCompilerFacility] proxy.
 *
 * The new endpoints work with the `compilation`-package types, so this bridge narrows the results back to the legacy `components`-package
 * types: the only [KaCompilationResult]/[KaCompilationOptions]/[KaCompiledFile] implementations also implement the legacy interfaces, so
 * the casts are safe. The new [KaNewCodeCompilationException] is rethrown as the legacy [KaCodeCompilationException].
 */
internal class KaCompilerFacilityBridge(
    override val analysisSessionProvider: () -> KaFirSession,
) : KaBaseSessionComponent<KaFirSession>(), KaCompilerFacility {
	private val log = LoggerFactory.getLogger(KaCompilerFacilityBridge::class.java)
    @Throws(KaCodeCompilationException::class)
    override fun compile(file: KtFile, options: KaCompilationOptions): KaCompilationResult =
        context(analysisSession) {
			log.debug(">>> Entering compile(file={},options={})", file, options)
            try {
                compileEndpoint(file, options).toLegacyResult()
            } catch (e: KaNewCodeCompilationException) {
				log.error("Exception in compile(file={},options={}): {}", file, options, e.message, e)
			log.debug("<<< Exiting compile(file={},options={})", file, options)
                throw KaCodeCompilationException(e.cause ?: e)
            }
        }

    override fun createCompilationOptions(init: KaCompilationOptionsBuilder.() -> Unit): KaCompilationOptions =
        context(analysisSession) {
			log.debug(">>> Entering createCompilationOptions(init={})", init)
            createCompilationOptionsEndpoint { (this as KaCompilationOptionsBuilder).init() } as KaCompilationOptions
			log.debug("<<< Exiting createCompilationOptions(init={})", init)
        }

    override fun KaCompilationOptions.modify(init: KaCompilationOptionsBuilder.() -> Unit): KaCompilationOptions =
        context(analysisSession) {
			log.debug(">>> Entering modify(init={})", init)
            this@modify.modifyEndpoint { (this as KaCompilationOptionsBuilder).init() } as KaCompilationOptions
			log.debug("<<< Exiting modify(init={})", init)
        }
}

private fun KaNewCompilationResult.toLegacyResult(): KaCompilationResult =
    when (this) {
		log.debug(">>> Entering toLegacyResult()")
        is KaNewCompilationResult.Success -> KaCompilationResult.Success(
            output = output.map { it as KaCompiledFile },
            capturedValues = capturedValues,
            canBeCached = canBeCached,
            mutedExceptions = mutedExceptions,
        )
		log.debug("toLegacyResult(): capturedValues → {}", capturedValues)
		log.debug("toLegacyResult(): mutedExceptions → {}", mutedExceptions)
		log.debug("toLegacyResult(): canBeCached → {}", canBeCached)
		log.debug("toLegacyResult(): output → {}", output)
		log.debug("toLegacyResult(): errors → {}", errors)
        is KaNewCompilationResult.Failure -> KaCompilationResult.Failure(
            errors = errors,
            mutedExceptions = mutedExceptions,
        )
		log.debug("<<< Exiting toLegacyResult()")
    }
