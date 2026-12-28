/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.common.clearurls

import android.content.res.AssetManager
import org.json.JSONObject
import java.net.URLDecoder

/** Immutable because the clipboard listener and sync service can run concurrently. */
class ClearUrlsRuleFilter(rawRules: String) {
    companion object {
        fun fromAssets(assets: AssetManager): ClearUrlsRuleFilter =
            assets.open("data.min.json").bufferedReader().use { ClearUrlsRuleFilter(it.readText()) }
    }

    private data class Provider(
        val urlPattern: Regex,
        val rules: List<Regex>,
        val rawRules: List<Regex>,
        val exceptions: List<Regex>,
        val redirections: List<Regex>
    )

    private val catalog = parseProviders(rawRules)
    private val urlPattern = Regex("^https?://", RegexOption.IGNORE_CASE)

    fun transform(text: String): String {
        if (!urlPattern.matchesAt(text, 0) || text.any(Char::isWhitespace)) return text
        var result = text
        for (provider in catalog) {
            if (!provider.urlPattern.containsMatchIn(result)) continue
            if (provider.exceptions.any { it.containsMatchIn(result) }) continue
            provider.redirections.forEach { redirection ->
                redirection.matchAt(result, 0)?.groupValues?.getOrNull(1)?.let {
                    val target = decodeUrl(it)
                    if (urlPattern.matchesAt(target, 0)) return target
                }
            }
            provider.rawRules.forEach { rule ->
                result = rule.replace(result, "")
            }
            if (provider.rules.isNotEmpty()) result = filterParameters(result, provider.rules)
        }
        return result
    }

    private fun parseProviders(rawRules: String): List<Provider> {
        val providers = JSONObject(rawRules).getJSONObject("providers")
        val result = mutableListOf<Provider>()
        val keys = providers.keys()
        while (keys.hasNext()) {
            val provider = providers.optJSONObject(keys.next()) ?: continue
            val pattern = provider.optString("urlPattern")
            if (pattern.isEmpty()) continue
            result += Provider(
                urlPattern = Regex(pattern, RegexOption.IGNORE_CASE),
                rules = provider.regexList("rules") + provider.regexList("referralMarketing"),
                rawRules = provider.regexList("rawRules"),
                exceptions = provider.regexList("exceptions"),
                redirections = provider.regexList("redirections")
            )
        }
        require(result.isNotEmpty()) { "Empty ClearURLs catalog" }
        return result
    }

    private fun JSONObject.regexList(key: String): List<Regex> {
        val array = optJSONArray(key) ?: return emptyList()
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                val pattern = array.optString(i)
                if (pattern.isNotEmpty()) add(Regex(pattern, RegexOption.IGNORE_CASE))
            }
        }
    }

    private fun decodeUrl(input: String): String {
        if (urlPattern.matchesAt(input, 0)) return input
        var value = input
        repeat(5) {
            val next = decodeComponent(value)
            if (next == value || urlPattern.matchesAt(next, 0)) return next
            value = next
        }
        return value
    }

    // Split before decoding. Re-encoding values would turn an escaped ampersand
    // into a separator or change the original spelling of a signed URL.
    private fun filterParameters(url: String, rules: List<Regex>): String {
        val fragment = url.indexOf('#').let { if (it < 0) url.length else it }
        val query = url.indexOf('?').takeIf { it in 0 until fragment } ?: fragment
        if (query == url.length && fragment == url.length) return url
        return buildString(url.length) {
            append(url, 0, query)
            if (query < fragment) appendFiltered('?', url.substring(query + 1, fragment), rules)
            if (fragment < url.length) appendFiltered('#', url.substring(fragment + 1), rules)
        }
    }

    private fun StringBuilder.appendFiltered(prefix: Char, raw: String, rules: List<Regex>) {
        var first = true
        for (pair in raw.splitToSequence('&')) {
            val name = decodeComponent(pair.substringBefore('='))
            if (rules.any { it.matches(name) }) continue
            append(if (first) prefix else '&')
            append(pair)
            first = false
        }
    }

    private fun decodeComponent(raw: String): String {
        if ('%' !in raw) return raw
        return try {
            URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
        } catch (_: IllegalArgumentException) {
            raw
        }
    }
}
