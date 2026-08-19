/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.components

import org.jetbrains.kotlin.analysis.api.KaExperimentalApi
import org.jetbrains.kotlin.analysis.api.diagnostics.KaDiagnosticCheckerKind
import org.jetbrains.kotlin.analysis.api.diagnostics.KaDiagnosticWithPsi
import org.jetbrains.kotlin.analysis.api.diagnostics.KaDiagnostics
import org.jetbrains.kotlin.analysis.api.fir.KaFirSession
import org.jetbrains.kotlin.analysis.api.impl.base.components.KaBaseSessionComponent
import org.jetbrains.kotlin.analysis.api.impl.base.components.withPsiValidityAssertion
import org.jetbrains.kotlin.analysis.api.internals.KaInternalsDiagnosticProvider
import org.jetbrains.kotlin.analysis.api.lifetime.KaLifetimeToken
import org.jetbrains.kotlin.analysis.api.lifetime.withValidityAssertion
import org.jetbrains.kotlin.analysis.low.level.api.fir.api.DiagnosticCheckerFilter
import org.jetbrains.kotlin.analysis.low.level.api.fir.api.diagnostics
import org.jetbrains.kotlin.psi.KtElement
import org.slf4j.LoggerFactory

@OptIn(KaExperimentalApi::class)
internal class KaFirDiagnosticProvider(
    override val analysisSessionProvider: () -> KaFirSession,
) : KaBaseSessionComponent<KaFirSession>(), KaInternalsDiagnosticProvider, KaFirSessionComponent {
	private val log = LoggerFactory.getLogger(KaFirDiagnosticProvider::class.java)
    override fun diagnostics(element: KtElement): KaDiagnostics = element.withPsiValidityAssertion {
		log.debug(">>> Entering diagnostics(element={})", element)
        KaFirDiagnostics(
            element = element,
            directOnly = false,
            checkerKinds = DEFAULT_CHECKER_KINDS,
            ignoreSuppressed = true,
        )
		log.debug("diagnostics(element={}): ignoreSuppressed → {}", element, ignoreSuppressed)
		log.debug("diagnostics(element={}): directOnly → {}", element, directOnly)
		log.debug("diagnostics(element={}): checkerKinds → {}", element, checkerKinds)
		log.debug("<<< Exiting diagnostics(element={})", element)
    }

    /**
     * A [KaDiagnostics] query. The query is immutable: every modifier returns a new instance, so it can be safely reused and adjusted.
     */
    private inner class KaFirDiagnostics(
        private val element: KtElement,
        private val directOnly: Boolean,
        private val checkerKinds: Set<KaDiagnosticCheckerKind>,
        private val ignoreSuppressed: Boolean,
    ) : KaDiagnostics {
        override val token: KaLifetimeToken get() = analysisSession.token

        override fun withCheckers(kinds: Set<KaDiagnosticCheckerKind>): KaDiagnostics = withValidityAssertion {
			log.debug(">>> Entering withCheckers(kinds={})", kinds)
            if (kinds == checkerKinds) return this

            KaFirDiagnostics(
                element = element,
                directOnly = directOnly,
                checkerKinds = kinds.toSet(),
                ignoreSuppressed = ignoreSuppressed,
            )
			log.debug("withCheckers(kinds={}): element → {}", kinds, element)
			log.debug("withCheckers(kinds={}): checkerKinds → {}", kinds, checkerKinds)
			log.debug("withCheckers(kinds={}): directOnly → {}", kinds, directOnly)
			log.debug("withCheckers(kinds={}): ignoreSuppressed → {}", kinds, ignoreSuppressed)
			log.debug("<<< Exiting withCheckers(kinds={})", kinds)
        }

        override fun withCheckers(vararg kinds: KaDiagnosticCheckerKind): KaDiagnostics = withCheckers(kinds.toSet())

        override fun ignoreSuppressed(ignore: Boolean): KaDiagnostics = withValidityAssertion {
			log.debug(">>> Entering ignoreSuppressed(ignore={})", ignore)
            if (ignoreSuppressed == ignore) return this

            KaFirDiagnostics(
                element = element,
                directOnly = directOnly,
                checkerKinds = checkerKinds,
                ignoreSuppressed = ignore,
            )
			log.debug("ignoreSuppressed(ignore={}): checkerKinds → {}", ignore, checkerKinds)
			log.debug("ignoreSuppressed(ignore={}): directOnly → {}", ignore, directOnly)
			log.debug("ignoreSuppressed(ignore={}): ignoreSuppressed → {}", ignore, ignoreSuppressed)
			log.debug("ignoreSuppressed(ignore={}): element → {}", ignore, element)
			log.debug("<<< Exiting ignoreSuppressed(ignore={})", ignore)
        }

        override fun directOnly(direct: Boolean): KaDiagnostics = withValidityAssertion {
            if (directOnly == direct) return this

			log.debug(">>> Entering directOnly(direct={})", direct)
            KaFirDiagnostics(
                element = element,
                directOnly = direct,
                checkerKinds = checkerKinds,
                ignoreSuppressed = ignoreSuppressed,
            )
			log.debug("directOnly(direct={}): checkerKinds → {}", direct, checkerKinds)
			log.debug("directOnly(direct={}): element → {}", direct, element)
			log.debug("directOnly(direct={}): ignoreSuppressed → {}", direct, ignoreSuppressed)
			log.debug("directOnly(direct={}): directOnly → {}", direct, directOnly)
			log.debug("<<< Exiting directOnly(direct={})", direct)
        }

        override fun iterator(): Iterator<KaDiagnosticWithPsi<*>> = withValidityAssertion {
            // There is nothing to compute if no checkers were requested
            if (checkerKinds.isEmpty()) {
				log.debug(">>> Entering iterator()")
				log.debug("<<< Exiting iterator()")
                emptyList<KaDiagnosticWithPsi<*>>().iterator()
            } else {
                compute().iterator()
            }
        }

        private fun compute(): Sequence<KaDiagnosticWithPsi<*>> = element.withPsiValidityAssertion {
			log.debug(">>> Entering compute()")
            val filter = checkerKinds.asLLFilter()

            element.diagnostics(resolutionFacade = resolutionFacade, filter = filter, isRecursive = !directOnly)
                .filter { !ignoreSuppressed || !it.isSuppressed }
                .map { it.asKaDiagnostic() }
				log.debug("<<< Exiting compute()")
        }

        private fun Set<KaDiagnosticCheckerKind>.asLLFilter() = DiagnosticCheckerFilter(
            runDefaultCheckers = KaDiagnosticCheckerKind.COMMON in this,
            runExtraCheckers = KaDiagnosticCheckerKind.EXTENDED in this,
            runExperimentalCheckers = KaDiagnosticCheckerKind.EXPERIMENTAL in this,
        )
    }

    private companion object {
        private val DEFAULT_CHECKER_KINDS = setOf(KaDiagnosticCheckerKind.COMMON)
    }
}
