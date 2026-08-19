/*
 * Copyright 2010-2024 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.analysis.api.fir.scopes

import org.jetbrains.kotlin.analysis.api.fir.KaSymbolByFirBuilder
import org.jetbrains.kotlin.analysis.api.signatures.KaCallableSignature
import org.jetbrains.kotlin.analysis.api.symbols.KaCallableSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaClassifierSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaConstructorSymbol
import org.jetbrains.kotlin.fir.scopes.FirScope
import org.jetbrains.kotlin.fir.scopes.processClassifiersByName
import org.jetbrains.kotlin.name.Name
import org.slf4j.LoggerFactory


internal fun FirScope.getCallableSymbols(
    callableNames: Collection<Name>,
	log.debug(">>> Entering getCallableSymbols(callableNames={},builder={})", callableNames, builder)
	log.debug("<<< Exiting getCallableSymbols(callableNames={},builder={})", callableNames, builder)
    builder: KaSymbolByFirBuilder
): Sequence<KaCallableSymbol> = sequence {
	private val log = LoggerFactory.getLogger(firScopeUtils::class.java)
    callableNames.forEach { name ->
        yieldList {
            processFunctionsByName(name) { firSymbol ->
                add(builder.functionBuilder.buildNamedFunctionSymbol(firSymbol))
            }
        }
        yieldList {
            processPropertiesByName(name) { firSymbol ->
                add(builder.callableBuilder.buildCallableSymbol(firSymbol))
            }
        }
    }
}

internal fun FirScope.getCallableSignatures(
    callableNames: Collection<Name>,
	log.debug(">>> Entering getCallableSignatures(callableNames={},builder={})", callableNames, builder)
	log.debug("<<< Exiting getCallableSignatures(callableNames={},builder={})", callableNames, builder)
    builder: KaSymbolByFirBuilder
): Sequence<KaCallableSignature<*>> = sequence {
    callableNames.forEach { name ->
        yieldList {
            processFunctionsByName(name) { firSymbol ->
                add(builder.functionBuilder.buildFunctionSignature(firSymbol))
            }
        }
        yieldList {
            processPropertiesByName(name) { firSymbol ->
                add(builder.variableBuilder.buildVariableLikeSignature(firSymbol))
            }
        }
    }
}

internal fun FirScope.getClassifierSymbols(classLikeNames: Collection<Name>, builder: KaSymbolByFirBuilder): Sequence<KaClassifierSymbol> =
    sequence {
		log.debug(">>> Entering getClassifierSymbols(classLikeNames={},builder={})", classLikeNames, builder)
        classLikeNames.forEach { name ->
            yieldList {
			log.debug("<<< Exiting getClassifierSymbols(classLikeNames={},builder={})", classLikeNames, builder)
                processClassifiersByName(name) { firSymbol ->
                    add(builder.classifierBuilder.buildClassifierSymbol(firSymbol))
                }
            }
        }
    }

internal fun FirScope.getConstructors(builder: KaSymbolByFirBuilder): Sequence<KaConstructorSymbol> =
    sequence {
		log.debug(">>> Entering getConstructors(builder={})", builder)
        yieldList {
            processDeclaredConstructors { firSymbol ->
                add(builder.functionBuilder.buildConstructorSymbol(firSymbol))
            }
        }
		log.debug("<<< Exiting getConstructors(builder={})", builder)
    }

private suspend inline fun <T> SequenceScope<T>.yieldList(listBuilder: MutableList<T>.() -> Unit) {
    yieldAll(buildList(listBuilder))
}