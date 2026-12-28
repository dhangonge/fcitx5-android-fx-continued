/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.view.KeyEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.coroutines.CoroutineContext

class MacroRunnerTest {
    @get:Rule val timeout = Timeout.seconds(5)

    private val key = KeyRef.Fcitx("Ctrl_L")

    @Test
    fun englishSingleLetterTapsUseVirtualKeysForWordHints() {
        for (letter in "MORNINGDATAZ") {
            val android = KeyRef.Android(KeyEvent.KEYCODE_A + (letter - 'A'))
            for (ref in listOf(KeyRef.Fcitx(letter.toString()), android)) {
                val tap = MacroAction(listOf(MacroStep.Tap(listOf(ref))))
                assertEquals(letter, tap.virtualEnglishLetter("keyboard-us"))
                assertNull(tap.virtualEnglishLetter("rime"))
                assertNull(tap.virtualEnglishLetter("pinyin"))
                assertNull(tap.virtualEnglishLetter(null))
            }
        }
    }

    @Test
    fun shortcutsAndCompositeMacrosRetainPhysicalKeySemantics() {
        val letter = KeyRef.Fcitx("a")
        val tap = MacroStep.Tap(listOf(letter))
        assertEquals('a', MacroAction(listOf(tap)).virtualEnglishLetter("keyboard-us"))
        listOf(
            listOf(tap, tap),
            listOf(MacroStep.Down(listOf(key)), tap, MacroStep.Up(listOf(key))),
            listOf(MacroStep.Shortcut(listOf(key), letter)),
            listOf(MacroStep.Tap(listOf(letter, letter))),
            listOf(MacroStep.Tap(listOf(KeyRef.Android(KeyEvent.KEYCODE_0)))),
            listOf(MacroStep.Tap(listOf(KeyRef.Fcitx("Shift_L")))),
            listOf(MacroStep.Tap(listOf(KeyRef.Fcitx("ß")))),
            listOf(MacroStep.Text("a"))
        ).forEach { assertNull(MacroAction(it).virtualEnglishLetter("keyboard-us")) }
    }

    // Advance only at explicit boundaries so a replacement can be cancelled before entry.
    private class QueuedDispatcher : CoroutineDispatcher() {
        private val pending = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            pending.addLast(block)
        }

        fun drain() {
            while (pending.isNotEmpty()) pending.removeFirst().run()
        }
    }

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

        val switch = MacroAction(listOf(MacroStep.LayerSwitch(KeyAction.LayerSwitchMode.OSL, "second")))
        val second = runner.start(
            this,
            switch,
            consumesOneShot = switch.hasOneShotLayerConsumingStep(),
            onConsumed = { consumed++ },
        ) { step, _ ->
            events += (step as MacroStep.LayerSwitch).target
        }
        joinAll(first, second)

        assertEquals(listOf("down:$key", "up:$key", "second"), events)
        assertEquals(1, consumed)
    }

    @Test
    fun cancellingWaitingReplacementCannotSkipKeyRelease() {
        checkRapidReplacement(startMiddle = true)
    }

    @Test
    fun cancellingQueuedReplacementCannotSkipKeyRelease() {
        checkRapidReplacement(startMiddle = false)
    }

    private fun checkRapidReplacement(startMiddle: Boolean) {
        val dispatcher = QueuedDispatcher()
        val scope = CoroutineScope(dispatcher)
        val allowRelease = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        var middleConsumed = 0
        val runner = MacroRunner(
            dispatchDown = { events += "down:$it" },
            dispatchUp = { events += "up:$it" },
        )

        fun replace(text: String, onConsumed: () -> Unit) = runner.start(
            scope,
            MacroAction(listOf(MacroStep.Text(text))),
            consumesOneShot = true,
            onConsumed = onConsumed,
        ) { step, _ -> events += (step as MacroStep.Text).text }

        try {
            val first = runner.start(
                scope,
                MacroAction(listOf(MacroStep.Down(listOf(key)))),
                consumesOneShot = true,
                onConsumed = { events += "consumed:first" },
            ) { _, keys ->
                keys.down(key)
                try {
                    awaitCancellation()
                } finally {
                    // Hold A in cleanup while B is replaced by C.
                    withContext(NonCancellable) { allowRelease.await() }
                }
            }
            dispatcher.drain()
            assertEquals(listOf("down:$key"), events)

            val second = replace("second") { middleConsumed++ }
            if (startMiddle) dispatcher.drain()
            val third = replace("third") { events += "consumed:third" }
            dispatcher.drain()

            assertTrue(first.isCancelled && !first.isCompleted)
            assertTrue(second.isCancelled)
            assertEquals(listOf("down:$key"), events)
            assertTrue(third.isActive)

            allowRelease.complete(Unit)
            dispatcher.drain()
            assertTrue(first.isCompleted && second.isCompleted && third.isCompleted)
            assertFalse(third.isCancelled)
            assertEquals(1, middleConsumed)
            assertEquals(
                listOf("down:$key", "up:$key", "consumed:first", "third", "consumed:third"),
                events,
            )
        } finally {
            allowRelease.complete(Unit)
            scope.cancel()
            dispatcher.drain()
        }
    }

    @Test
    fun cancellationDuringLayerSwitchSkipsFollowingText() = runBlocking {
        val events = mutableListOf<String>()
        val runner = MacroRunner(dispatchDown = {}, dispatchUp = {})
        val action = MacroAction(
            listOf(MacroStep.LayerSwitch(KeyAction.LayerSwitchMode.TO, "symbols"), MacroStep.Text("stale")),
        )
        val job = runner.start(
            this,
            action,
            consumesOneShot = action.hasOneShotLayerConsumingStep(),
            onConsumed = { events += "consumed" },
        ) { step, _ ->
            events += "step"
            if (step is MacroStep.LayerSwitch) runner.cancel()
        }
        job.join()

        assertTrue(job.isCancelled)
        assertEquals(listOf("step", "consumed"), events)
    }

    @Test
    fun synchronousCancellationFromCleanupStopsTheReplacement() = runBlocking {
        val scope = CoroutineScope(coroutineContext + Dispatchers.Unconfined)
        val events = mutableListOf<String>()
        val runner = MacroRunner(dispatchDown = {}, dispatchUp = {})
        val action = MacroAction(listOf(MacroStep.Text("text")))
        val first = runner.start(scope, action, consumesOneShot = true, onConsumed = {
            events += "consumed:first"
            runner.cancel()
        }) { _, _ -> awaitCancellation() }
        val second = runner.start(scope, action, consumesOneShot = true, onConsumed = {
            events += "consumed:second"
        }) { _, _ -> events += "second" }
        joinAll(first, second)

        assertTrue(first.isCancelled && second.isCancelled)
        assertEquals(listOf("consumed:first", "consumed:second"), events)
    }

    @Test
    fun exceptionDuringTapReleasesKeyAndConsumesOnce() = runBlocking {
        val events = mutableListOf<String>()
        var consumed = 0
        var caught: Throwable? = null
        val exceptions = CoroutineExceptionHandler { _, error -> caught = error }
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
        assertTrue(caught is IllegalStateException)
        assertEquals("injected pause failure", caught?.message)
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
            MacroAction(listOf(MacroStep.Text("must not run"))),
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
