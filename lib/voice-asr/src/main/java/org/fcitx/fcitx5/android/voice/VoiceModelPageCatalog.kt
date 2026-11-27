/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.voice

import org.fcitx.fcitx5.android.voice.engine.ModelKind
import org.fcitx.fcitx5.android.voice.engine.RemoteModel

internal object VoiceModelPageCatalog {
    fun downloadable(catalog: List<RemoteModel>, installed: Set<String>, kind: ModelKind?): List<RemoteModel> =
        catalog.distinctBy { it.id }.filter { it.id !in installed && (kind == null || it.kind == kind) }

    fun label(catalog: List<RemoteModel>, id: String): String = catalog.firstOrNull { it.id == id }?.label ?: id

    fun usesMirror(model: RemoteModel, githubSelected: Boolean): Boolean = model.hasMirror && !githubSelected

    fun downloadBytes(model: RemoteModel, githubSelected: Boolean): Long =
        if (usesMirror(model, githubSelected)) model.mirrorBytes else model.archiveBytes
}
