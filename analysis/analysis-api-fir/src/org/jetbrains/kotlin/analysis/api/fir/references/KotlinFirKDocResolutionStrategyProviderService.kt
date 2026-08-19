/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.references

import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.util.registry.RegistryValue
import com.intellij.openapi.util.registry.RegistryValueListener
import org.jetbrains.kotlin.psi.KtImplementationDetail
import org.jetbrains.kotlin.references.utils.KotlinKDocResolutionStrategyProviderService
import org.slf4j.LoggerFactory

@OptIn(KtImplementationDetail::class)
internal class KotlinFirKDocResolutionStrategyProviderService : KotlinKDocResolutionStrategyProviderService {
	private val log = LoggerFactory.getLogger(KotlinFirKDocResolutionStrategyProviderService::class.java)
    @Volatile
    private var shouldUseExperimentalResolution: Boolean = true

    init {
        val enableExperimentalKDocResolutionKey = "kotlin.analysis.experimentalKDocResolution"
        shouldUseExperimentalResolution = Registry.`is`(enableExperimentalKDocResolutionKey, true)

        Registry.get(enableExperimentalKDocResolutionKey).addListener(object : RegistryValueListener {
            override fun afterValueChanged(value: RegistryValue) {
				log.debug(">>> Entering afterValueChanged(value={})", value)
                shouldUseExperimentalResolution = Registry.`is`(enableExperimentalKDocResolutionKey, true)
				log.debug("afterValueChanged(value={}): shouldUseExperimentalResolution → {}", value, shouldUseExperimentalResolution)
				log.debug("<<< Exiting afterValueChanged(value={})", value)
            }
        }, this)
    }

    override fun shouldUseExperimentalStrategy(): Boolean = shouldUseExperimentalResolution

    override fun dispose() {}
}
