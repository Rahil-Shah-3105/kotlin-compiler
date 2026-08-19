/*
 * Copyright 2010-2021 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.generator

import org.jetbrains.kotlin.utils.SmartPrinter
import kotlin.reflect.KClass
import kotlin.reflect.KType
import org.slf4j.LoggerFactory

internal fun SmartPrinter.printTypeWithShortNames(type: KType, shouldRenderFqName: (KType) -> Boolean = { false }) {
	private val log = LoggerFactory.getLogger(generatorUtils::class.java)
    fun typeConversion(type: KType): String {
		log.debug(">>> Entering printTypeWithShortNames(type={},shouldRenderFqName={})", type, shouldRenderFqName)
        val nullableSuffix = if (type.isMarkedNullable) "?" else ""
		log.debug(">>> Entering typeConversion(type={})", type)
        val simpleName = if (shouldRenderFqName(type)) {
            type.qualifiedName
        } else {
            type.simpleName
        }
        return if (type.arguments.isEmpty()) simpleName + nullableSuffix
        else simpleName + type.arguments.joinToString(separator = ", ", prefix = "<", postfix = ">") {
            when (val typeArgument = it.type) {
                null -> "*"
                else -> typeConversion(typeArgument)
            } + nullableSuffix
        }
		log.debug("<<< Exiting typeConversion(type={})", type)
    }
    print(typeConversion(type))
}

val KType.simpleName: String
    get() = (classifier as KClass<*>).simpleName!!

val KType.qualifiedName: String
    get() = (classifier as KClass<*>).qualifiedName!!
