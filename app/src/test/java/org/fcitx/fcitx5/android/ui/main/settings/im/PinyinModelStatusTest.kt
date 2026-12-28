/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.im

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PinyinModelStatusTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun onlyBuiltinPinyinEnginesNeedThisPlugin() {
        assertTrue(PinyinModelStatus.appliesTo("pinyin"))
        assertTrue(PinyinModelStatus.appliesTo("shuangpin"))
        for (ime in listOf("rime", "keyboard-us", "table-pinyin", "rime:pinyin", ""))
            assertFalse(PinyinModelStatus.appliesTo(ime))
    }

    @Test fun checksBothMergedAssetsIncludingEmptyAndRemovedFiles() {
        fun status() = PinyinModelStatus.inspect(folder.root)
        assertEquals(PinyinModelStatus.MissingModel, status())
        val model = folder.newFile("zh_CN.lm")
        assertEquals(PinyinModelStatus.MissingModel, status())
        model.writeText("model")
        assertEquals(PinyinModelStatus.MissingPredictions, status())
        val prediction = folder.newFile("zh_CN.lm.predict")
        assertEquals(PinyinModelStatus.MissingPredictions, status())
        prediction.writeText("predict")
        assertEquals(PinyinModelStatus.Ready, status())
        assertTrue(model.delete())
        assertEquals(PinyinModelStatus.MissingModel, status())
    }
}
