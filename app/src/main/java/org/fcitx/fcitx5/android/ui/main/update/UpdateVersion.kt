/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.update

internal data class UpdateVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val forkCounter: Int = 0,
    val commitDistance: Int = 0
) : Comparable<UpdateVersion> {
    override fun compareTo(other: UpdateVersion) = compareValuesBy(
        this, other, UpdateVersion::major, UpdateVersion::minor, UpdateVersion::patch,
        UpdateVersion::forkCounter, UpdateVersion::commitDistance
    )

    companion object {
        // git describe appends distance and hash to either a fork tag or a plain upstream tag.
        private val version = Regex(
            """(\d+)\.(\d+)\.(\d+)(?:-[A-Za-z][A-Za-z0-9_]*-(\d+))?(?:-(\d+)-g[0-9a-fA-F]+)?"""
        )

        fun extract(source: String) = version.find(source)?.value

        fun parse(source: String): UpdateVersion? {
            val parts = version.find(source)?.groupValues ?: return null
            return UpdateVersion(
                parts[1].toIntOrNull() ?: return null,
                parts[2].toIntOrNull() ?: return null,
                parts[3].toIntOrNull() ?: return null,
                parts[4].ifEmpty { "0" }.toIntOrNull() ?: return null,
                parts[5].ifEmpty { "0" }.toIntOrNull() ?: return null
            )
        }
    }
}
