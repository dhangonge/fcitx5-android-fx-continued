/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.view.KeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/** Serializes macros and guarantees paired key-up events on every exit path. */
internal class MacroRunner(
    private val dispatchDown: (KeyRef) -> Unit,
    private val dispatchUp: (KeyRef) -> Unit,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    internal inner class Keys {
        private val held = mutableListOf<KeyRef>()

        fun down(key: KeyRef) {
            held.add(key)
            dispatchDown(key)
        }

        fun up(key: KeyRef) {
            val index = held.indexOfLast { it == key }
            dispatchUp(key)
            if (index >= 0) held.removeAt(index)
        }

        suspend fun tap(key: KeyRef, holdMs: Long = 50L) {
            down(key)
            pause(holdMs)
            up(key)
        }

        internal fun releaseAll() {
            while (held.isNotEmpty()) {
                val key = held.removeAt(held.lastIndex)
                runCatching { dispatchUp(key) }
            }
        }
    }

    private val lock = Any()
    private var current: Job? = null

    // A cancelled waiter may finish before the macro that still owns the keys.
    // Keep ownership through cleanup, independently of the latest requested job.
    private val execution = Mutex()

    fun start(
        scope: CoroutineScope,
        action: MacroAction,
        consumesOneShot: Boolean,
        onConsumed: () -> Unit,
        executeStep: suspend (MacroStep, Keys) -> Unit,
    ): Job = synchronized(lock) {
        val consumed = AtomicBoolean()
        val consumeOnce = {
            if (consumesOneShot && consumed.compareAndSet(false, true)) {
                runCatching(onConsumed)
            }
        }
        val next = scope.launch(start = CoroutineStart.LAZY) {
            execution.withLock {
                val keys = Keys()
                try {
                    for (step in action.steps) {
                        ensureActive()
                        executeStep(step, keys)
                    }
                } finally {
                    withContext(NonCancellable) {
                        keys.releaseAll()
                        consumeOnce()
                    }
                }
            }
        }
        val previous = current
        current = next
        next.invokeOnCompletion {
            if (next.isCancelled) consumeOnce()
            synchronized(lock) { if (current === next) current = null }
        }
        // Cancellation can synchronously call onConsumed and re-enter start() or cancel().
        previous?.cancel()
        next.start()
        next
    }

    fun cancel() {
        synchronized(lock) { current?.cancel() }
    }
}

internal fun MacroAction.hasOneShotLayerConsumingStep(): Boolean = steps.any { step ->
    when (step) {
        is MacroStep.Down -> step.keys.isNotEmpty()
        is MacroStep.Up -> step.keys.isNotEmpty()
        is MacroStep.Tap -> step.keys.isNotEmpty()
        is MacroStep.Text -> step.text.isNotEmpty()
        is MacroStep.Edit -> step.action.isNotBlank()
        is MacroStep.AppAction -> step.id.isNotBlank()
        is MacroStep.Shortcut -> true
        is MacroStep.LayerSwitch -> false
    }
}

// The English engine can disable word hints for physical events. A single letter on
// a custom keyboard should act like AlphabetKey, while shortcuts and Rime need raw events.
internal fun MacroAction.virtualEnglishLetter(ime: String?): Char? {
    if (ime != "keyboard-us") return null
    val tap = steps.singleOrNull() as? MacroStep.Tap ?: return null
    return when (val key = tap.keys.singleOrNull()) {
        is KeyRef.Fcitx -> key.code.singleOrNull()?.takeIf { it in 'a'..'z' || it in 'A'..'Z' }
        is KeyRef.Android -> if (key.code in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
            'A' + (key.code - KeyEvent.KEYCODE_A)
        } else null
        null -> null
    }
}
