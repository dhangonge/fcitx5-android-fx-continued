/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

internal class ScreenshotPolicy(
    private val startedAtMillis: Long,
    downloadPath: String?,
    handled: Set<String>
) {
    private val downloadFolder = downloadPath.orEmpty().trim('/').lowercase()
        .removePrefix("storage/emulated/0/")
        .let { if (it.startsWith("storage/")) it.split('/', limit = 3).getOrNull(2).orEmpty() else it }
    private val seen = handled.mapTo(linkedSetOf()) { key ->
        // Previous versions included the filename, which can change when sharing or renaming.
        key.substringBefore('|') + "|" + key.substringAfterLast('|')
    }

    private fun earliestMillis(now: Long) = maxOf(startedAtMillis, now - 120_000L)

    fun earliestSecond(now: Long) = earliestMillis(now) / 1000L

    fun accept(
        id: Long,
        name: String,
        bucket: String,
        relativePath: String,
        addedSeconds: Long,
        takenMillis: Long,
        now: Long
    ): Boolean {
        if ("$id|$addedSeconds" in seen) return false
        if (addedSeconds !in earliestSecond(now)..(now / 1000L)) return false
        val captured = takenMillis.takeIf { it > 0L } ?: (addedSeconds * 1000L)
        if (captured !in earliestMillis(now)..now) return false

        val path = relativePath.trim('/').lowercase()
        val folder = path.ifEmpty { bucket.lowercase() }
        if (folder.isEmpty() || folder == downloadFolder) return false
        if (path.isEmpty() && folder == downloadFolder.substringAfterLast('/')) return false
        // A screenshot forwarded into Downloads or a chat album is not a new screen capture.
        val leaf = folder.substringAfterLast('/')
        val parent = folder.substringBeforeLast('/', "")
        if (parent.isNotEmpty() && parent !in roots) return false
        if (leaf !in screenshotFolders && folder !in roots) return false
        return captureName.containsMatchIn(name)
    }

    fun markHandled(id: Long, addedSeconds: Long): Set<String> {
        seen.add("$id|$addedSeconds")
        while (seen.size > HISTORY_LIMIT) seen.remove(seen.first())
        return seen.toSet()
    }

    companion object {
        const val HISTORY_LIMIT = 256
        private val roots = setOf("pictures", "dcim")
        private val screenshotFolders = setOf(
            "screenshots", "screenshot", "screen shots", "screen_shots", "screen-shots",
            "screen shot", "screen_shot", "screen-shot", "截屏", "截图", "截圖", "屏幕截图", "螢幕截圖"
        )
        private val captureName = Regex(
            """^(?:screen[ _-]?shot|截屏|截图|截圖|屏幕截图|螢幕截圖)(?:[ _.-]|[0-9])""",
            RegexOption.IGNORE_CASE
        )
    }
}
