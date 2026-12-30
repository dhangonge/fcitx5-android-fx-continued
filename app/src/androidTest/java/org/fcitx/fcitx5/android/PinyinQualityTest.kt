/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android

import android.os.SystemClock
import android.util.Log
import org.fcitx.fcitx5.android.core.CapabilityFlag
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.core.data.DataManager
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.FcitxKeyAction
import org.fcitx.fcitx5.android.input.keyboard.PinyinTouch
import org.fcitx.fcitx5.android.ui.main.settings.im.PinyinModelStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

/** Runs before the editing tests on a clean CI image. Never select or learn from a sample. */
class PinyinQualityTest {
    private val clean = PinyinSamples.cases.filter { it.id % 2 == 0 }
    private val slips = PinyinSamples.cases

    @Test
    fun syntheticPinyin() = withEngine(timeoutMs = 600000) {
        val plugin = "org.fcitx.fcitx5.android.plugin.pinyinlm.debug"
        val state = requireNotNull(DataManager.pluginState.value)
        val activity = DataManager.pluginActivities(plugin).isNotEmpty()
        val signed = DataManager.hasSameSignature(plugin)
        val loaded = state.loaded.any { it.packageName == plugin }
        Log.i("InputReplay", "model activity=$activity signed=$signed loaded=$loaded " +
            "error=${state.failed[plugin]?.javaClass?.simpleName}")
        val default = getAddonConfig("pinyin")["cfg"]["Fuzzy"]["Correction"].value
        assertEquals("QWERTY", default)
        assertEquals(PinyinModelStatus.Ready, PinyinModelStatus.read())
        assertTrue(loaded)
        verifyAsset("sc.dict", "e82c66be594be96ab19b63dc007e49b625a28f4ddd59adb508cf931decf7a281")
        verifyAsset("zh_CN.lm", "6befd99fc39dc4eb8ba4410d24109fe73b94ee4655fa252ba739cbc308e349a7")
        verifyAsset("zh_CN.lm.predict", "f59cbac68ccba851aebc347169d927ef7ac49d10f708092bc6cbd16232f7197a")
        configure("None")
        val literal = replay("literal", clean, slip = false)
        configure(default)
        val baseline = replay("clean", clean, slip = false)
        val offset = replay("slip", slips, slip = true)
        reportChanges("default", literal, baseline)
        reportRecall("default", baseline, offset)

        val edge = replay("touch_clean", clean, slip = false, touch = true)
        val corrected = replay("touch_slip", slips, slip = true, touch = true)
        reportChanges("touch", baseline, edge)
        reportRecall("touch", baseline, corrected)
        val gained = offset.indices.filter { offset[it] == 0 && corrected[it] in 1..5 }
        Log.i("InputReplay", "touch previously_missing_to_top5=${gained.size} ids=${gained.joinToString(",")}")
        for (limit in listOf(1, 5)) {
            assertTrue("clean top-$limit loss", baseline.indices.none {
                baseline[it] in 1..limit && edge[it] !in 1..limit
            })
            assertTrue("slip top-$limit loss", offset.indices.none {
                offset[it] in 1..limit && corrected[it] !in 1..limit
            })
        }
        assertTrue("No missing target recovered", gained.isNotEmpty())
        verifyFallbacks(gained.map { slips[it] }.firstOrNull { it.position < it.raw.lastIndex } ?: slips[5])
    }

    private suspend fun FcitxAPI.verifyFallbacks(sample: PinyinSamples.Case) {
        val keys = sample.input(slip = true)
        suspend fun type(
            touch: Boolean, changeSession: Boolean = false, guard: () -> Boolean = { true }
        ): List<Pair<String, String>> {
            reset()
            keys.forEachIndexed { i, c ->
                val key = FcitxKeyAction(c.toString())
                if (!touch) {
                    sendKey(key.act, key.states.states, key.code, key.up)
                } else {
                    val session = if (changeSession && i > sample.position) 2L else 1L
                    val side = PinyinTouch.side(sample.x(i, true), 50f, 100, 100)
                    val added = sendPinyinTap(key.act, key.code, side, session) { i < keys.lastIndex || guard() }
                    if (i == keys.lastIndex) assertFalse("Fallback inserted a suggestion", added)
                }
            }
            return getCandidates(0, 16).map { it.text to it.comment }
        }
        val base = type(false)
        assertTrue(base.isNotEmpty() && base.none { it.first == sample.target })
        assertEquals(base, type(true) { false })
        // A newer key can arrive between dispatch of the raw letter and the dictionary lookup.
        var checks = 0
        assertEquals(base, type(true) { ++checks == 1 })
        if (sample.position < keys.lastIndex) assertEquals(base, type(true, changeSession = true))
        try {
            for (flag in listOf(CapabilityFlag.Sensitive, CapabilityFlag.Password)) {
                reset()
                setCapFlags(CapabilityFlags(CapabilityFlags.DefaultFlags.flags or flag.flag))
                assertEquals(type(false), type(true))
            }
        } finally {
            reset()
            setCapFlags(CapabilityFlags.DefaultFlags)
        }
        configure("None")
        assertEquals(type(false), type(true))
        Log.i("InputReplay", "Touch fallbacks matched ordinary keys for stale, private and disabled inputs")
    }

    private fun verifyAsset(name: String, expected: String) {
        val digest = MessageDigest.getInstance("SHA-256")
        DataManager.dataDir.resolve("usr/share/libime/$name").inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        assertEquals(name, expected, digest.digest().joinToString("") { "%02x".format(it) })
    }

    private suspend fun FcitxAPI.configure(layout: String) {
        reset()
        setAddonConfig("pinyin", RawConfig(arrayOf(
            RawConfig("CloudPinyinEnabled", false),
            RawConfig("Prediction", false),
            RawConfig("PreeditMode", "Do not show"),
            RawConfig("Fuzzy", arrayOf(RawConfig("Correction", layout)))
        )))
        val config = getAddonConfig("pinyin")["cfg"]
        assertEquals(layout, config["Fuzzy"]["Correction"].value)
        assertEquals("False", config["CloudPinyinEnabled"].value)
        assertEquals("False", config["Prediction"].value)
    }

    private suspend fun FcitxAPI.replay(
        group: String,
        samples: List<PinyinSamples.Case>,
        slip: Boolean,
        touch: Boolean = false
    ): List<Int> {
        val time = ArrayList<Long>()
        val ranks = samples.map { sample ->
            reset()
            for ((index, c) in sample.input(slip).withIndex()) {
                val key = FcitxKeyAction(c.toString())
                val start = SystemClock.elapsedRealtimeNanos()
                if (touch) {
                    val side = PinyinTouch.side(sample.x(index, slip), 50f, 100, 100)
                    sendPinyinTap(key.act, key.code, side, 1L) { true }
                } else {
                    sendKey(key.act, key.states.states, key.code, key.up)
                }
                time.add((SystemClock.elapsedRealtimeNanos() - start) / 1000)
            }
            rank(sample.target)
        }
        val missing = samples.indices.filter { ranks[it] == 0 }.map { samples[it].id }
        Log.i("InputReplay", "quality seed=${PinyinSamples.seed} group=$group n=${ranks.size} " +
            "top1=${ranks.count { it == 1 }} top5=${ranks.count { it in 1..5 }} " +
            "missing=${missing.size} ids=${missing.joinToString(",")}")
        logTiming("$group dispatch_us", time)
        return ranks
    }

    // Zero denotes absence from the complete bulk list, not just the first page.
    private suspend fun FcitxAPI.rank(target: String): Int {
        var offset = 0
        while (true) {
            val batch = getCandidates(offset, 64)
            val idx = batch.indexOfFirst { it.text == target }
            if (idx >= 0) return offset + idx + 1
            if (batch.size < 64) return 0
            offset += batch.size
        }
    }

    private fun reportChanges(label: String, original: List<Int>, actual: List<Int>) {
        val hits = original.indices.filter { original[it] == 1 }
        val lost = hits.filter { actual[it] != 1 }
        Log.i("InputReplay", "$label clean_top1_losses=${lost.size}/${hits.size} " +
            "ids=${lost.joinToString(",") { clean[it].id.toString() }}")
    }

    private fun reportRecall(label: String, original: List<Int>, actual: List<Int>) {
        val eligible = slips.indices.filter { original[it / 2] == 1 }
        Log.i("InputReplay", "$label eligible=${eligible.size} " +
            "recovered1=${eligible.count { actual[it] == 1 }} " +
            "recovered5=${eligible.count { actual[it] in 1..5 }}")
    }
}

internal fun logTiming(label: String, micros: List<Long>) {
    val sorted = micros.sorted()
    fun p(percent: Int) = sorted[(percent * sorted.size - 1) / 100]
    Log.i("InputReplay", "$label n=${sorted.size} p50=${p(50)} p95=${p(95)} p99=${p(99)}")
}
