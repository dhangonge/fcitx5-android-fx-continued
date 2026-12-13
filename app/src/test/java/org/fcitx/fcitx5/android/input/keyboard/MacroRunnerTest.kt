/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MacroRunnerTest {
    private val key = KeyRef.Fcitx("Ctrl_L")

    @Test
    fun completedMacroReleasesKeysLeftDownAndConsumesOnce() = runBlocking {
        val events = mutableListOf<String>()
        var consumed = 0
        val runner = MacroRunner(
            dispatchDown = { events += "down:$it" },
            dispatchUp = { events += "up:$it" },
            pause = {},
        )
        val action = MacroAction(listOf(MacroStep.Down(listOf(key))))

        val job = runner.start(this, action, consumesOneShot = true, onConsumed = { consumed++ }) { step, keys ->
            if (step is MacroStep.Down) step.keys.forEach(keys::down)
        }
        job.join()

        assertEquals(listOf("down:$key", "up:$key"), events)
        assertEquals(1, consumed)
    }

    @Test
    fun newMacroWaitsForCancelledMacroToReleaseKeys() = runBlocking {
        val events = mutableListOf<String>()
        val started = CompletableDeferred<Unit>()
        var consumed = 0
        val runner = MacroRunner(
            dispatchDown = { events += "down:$it" },
            dispatchUp = { events += "up:$it" },
            pause = {},
        )
        val first = runner.start(
            this,
            MacroAction(listOf(MacroStep.Text("hold"))),
            consumesOneShot = true,
            onConsumed = { consumed++ },
        ) { _, keys ->
            keys.down(key)
            started.complete(Unit)
            awaitCancellation()
        }
        started.await()

        val second = runner.start(
            this,
            MacroAction(emptyList()),
            consumesOneShot = false,
            onConsumed = { consumed++ },
        ) { _, _ ->
            events += "second"
        }
        joinAll(first, second)

        assertEquals(listOf("down:$key", "up:$key", "second"), events)
        assertEquals(1, consumed)
    }

    @Test
    fun exceptionDuringTapReleasesKeyAndConsumesOnce() = runBlocking {
        val events = mutableListOf<String>()
        var consumed = 0
        val exceptions = CoroutineExceptionHandler { _, _ -> }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + exceptions)
        val runner = MacroRunner(
            dispatchDown = { events += "down:$it" },
            dispatchUp = { events += "up:$it" },
            pause = { error("injected pause failure") },
        )
        val action = MacroAction(listOf(MacroStep.Tap(listOf(key))))

        val job = runner.start(scope, action, consumesOneShot = true, onConsumed = { consumed++ }) { step, keys ->
            if (step is MacroStep.Tap) step.keys.forEach { keys.tap(it) }
        }
        job.join()
        scope.cancel()

        assertTrue(job.isCancelled)
        assertEquals(listOf("down:$key", "up:$key"), events)
        assertEquals(1, consumed)
    }

    @Test
    fun cancelledScopeBeforeStartStillConsumesOnce() = runBlocking {
        var consumed = 0
        val parent = SupervisorJob().apply { cancel() }
        val scope = CoroutineScope(parent + Dispatchers.Unconfined)
        val runner = MacroRunner(
            dispatchDown = {},
            dispatchUp = {},
            pause = {},
        )

        val job = runner.start(
            scope,
            MacroAction(emptyList()),
            consumesOneShot = true,
            onConsumed = { consumed++ },
        ) { _, _ -> error("cancelled scope must not execute the macro") }
        job.join()
        scope.cancel()

        assertTrue(job.isCancelled)
        assertEquals(1, consumed)
    }

    @Test
    fun cancellingRunnerReleasesPressedKeyAndConsumesOnce() = runBlocking {
        val events = mutableListOf<String>()
        val started = CompletableDeferred<Unit>()
        var consumed = 0
        val runner = MacroRunner(
            dispatchDown = { events += "down:$it" },
            dispatchUp = { events += "up:$it" },
            pause = {},
        )
        val job = runner.start(
            this,
            MacroAction(listOf(MacroStep.Text("hold"))),
            consumesOneShot = true,
            onConsumed = { consumed++ },
        ) { _, keys ->
            keys.down(key)
            started.complete(Unit)
            awaitCancellation()
        }
        started.await()

        runner.cancel()
        job.join()

        assertEquals(listOf("down:$key", "up:$key"), events)
        assertEquals(1, consumed)
    }
}
