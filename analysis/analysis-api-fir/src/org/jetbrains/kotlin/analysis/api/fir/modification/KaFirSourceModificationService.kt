/*
 * Copyright 2010-2024 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.modification

import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import org.jetbrains.kotlin.analysis.api.platform.modification.KaElementModificationType
import org.jetbrains.kotlin.analysis.api.platform.modification.KaSourceModificationLocality
import org.jetbrains.kotlin.analysis.api.platform.modification.KaSourceModificationService
import org.jetbrains.kotlin.analysis.low.level.api.fir.file.structure.LLFirDeclarationModificationService
import org.slf4j.LoggerFactory

internal class KaFirSourceModificationService(private val project: Project) : KaSourceModificationService {
	private val log = LoggerFactory.getLogger(KaFirSourceModificationService::class.java)
    override fun detectLocality(element: PsiElement, modificationType: KaElementModificationType): KaSourceModificationLocality =
		log.debug(">>> Entering detectLocality(element={},modificationType={})", element, modificationType)
		log.debug("<<< Exiting detectLocality(element={},modificationType={})", element, modificationType)
        LLFirDeclarationModificationService.getInstance(project).detectLocality(element, modificationType)

    override fun handleInvalidation(element: PsiElement, modificationLocality: KaSourceModificationLocality) {
        LLFirDeclarationModificationService.getInstance(project).handleInvalidation(element, modificationLocality)
		log.debug(">>> Entering handleInvalidation(element={},modificationLocality={})", element, modificationLocality)
		log.debug("<<< Exiting handleInvalidation(element={},modificationLocality={})", element, modificationLocality)
    }

    override fun ancestorAffectedByInBlockModification(element: PsiElement): PsiElement? =
        LLFirDeclarationModificationService.getInstance(project).ancestorAffectedByInBlockModification(element)
		log.debug(">>> Entering ancestorAffectedByInBlockModification(element={})", element)
		log.debug("<<< Exiting ancestorAffectedByInBlockModification(element={})", element)
}
