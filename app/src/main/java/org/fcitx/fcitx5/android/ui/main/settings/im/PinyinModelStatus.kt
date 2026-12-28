/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.im

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.core.data.DataManager
import java.io.File

internal enum class PinyinModelStatus {
    Ready, MissingModel, MissingPredictions;

    companion object {
        fun appliesTo(ime: String) = ime == "pinyin" || ime == "shuangpin"

        suspend fun read() = withContext(Dispatchers.IO) {
            inspect(DataManager.dataDir.resolve("usr/share/libime"))
        }

        // A package may be installed but its data may not have been merged yet.
        fun inspect(directory: File): PinyinModelStatus {
            fun available(name: String) = directory.resolve(name).run {
                isFile && canRead() && length() > 0L
            }
            return when {
                !available("zh_CN.lm") -> MissingModel
                !available("zh_CN.lm.predict") -> MissingPredictions
                else -> Ready
            }
        }
    }
}
