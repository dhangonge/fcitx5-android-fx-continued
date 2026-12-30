/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android

import android.os.SystemClock
import android.util.Log
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.core.data.DataManager
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.FcitxKeyAction
import org.fcitx.fcitx5.android.ui.main.settings.im.PinyinModelStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs before the editing tests on a clean CI image. Never select or learn from a sample. */
class PinyinQualityTest {
    private val clean = PinyinSamples.cases.filter { it.id % 2 == 0 }
    private val slips = PinyinSamples.cases

    @Test
    fun syntheticPinyin() = withEngine {
        assertEquals(PinyinModelStatus.Ready, PinyinModelStatus.read())
        assertTrue(DataManager.dataDir.resolve("usr/share/libime/sc.dict").length() > 0)
        val default = getAddonConfig("pinyin")["cfg"]["Fuzzy"]["Correction"].value
        assertEquals("QWERTY", default)
        configure("None")
        val literal = replay("literal", clean, slip = false)
        configure(default)
        val baseline = replay("clean", clean, slip = false)
        val offset = replay("slip", slips, slip = true)
        reportChanges("default", literal, baseline)
        reportRecall("default", baseline, offset)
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
        slip: Boolean
    ): List<Int> {
        val time = ArrayList<Long>()
        val ranks = samples.map { sample ->
            reset()
            for (c in sample.input(slip)) {
                val key = FcitxKeyAction(c.toString())
                val start = SystemClock.elapsedRealtimeNanos()
                sendKey(key.act, key.states.states, key.code, key.up)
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
