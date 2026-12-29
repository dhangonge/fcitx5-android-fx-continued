/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard

import org.fcitx.fcitx5.android.common.clearurls.ClearUrlsPluginRuntime
import org.fcitx.fcitx5.android.common.clearurls.ClearUrlsRuleFilter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ClearUrlsRuleFilterTest {
    private val rules = ClearUrlsRuleFilter(
        """{"providers":{"test":{
            "urlPattern":"^https?://example[.]org/",
            "rules":["utm_.*"],"referralMarketing":["ref"],
            "exceptions":["/keep/"],"rawRules":["/promo/"],
            "redirections":["^https?://example[.]org/go[?]url=(.*)"]
        }}}"""
    )
    private val source = "https://example.org/?ok=a%26b&utm_source=FX"
    private val clean = "https://example.org/?ok=a%26b"

    @After
    fun removeTestRules() {
        HostClipboardFilter.replace(null)
    }

    @Test
    fun installedCatalogUsesTheSameFormatAndMatchesTrackingParameters() {
        val path = "plugin/clipboard-filter/ClearURLsRules/data.min.json"
        val catalog = listOf(File("..", path), File(path)).first { it.isFile }
        assertEquals(clean, ClearUrlsRuleFilter(catalog.readText()).transform(source))
    }

    @Test
    fun leavesTheSpellingOfUnrelatedKeysAndValuesAlone() {
        val url = "https://example.org/?name=小企鹅&k=&k=a%26b%3Dc&k=A+B&%75tm_source=FX&bad=%ZZ#x=1&ref=2"
        assertEquals("https://example.org/?name=小企鹅&k=&k=a%26b%3Dc&k=A+B&bad=%ZZ#x=1", rules.transform(url))
        assertEquals("https://example.org/", rules.transform("https://example.org/?UTM_source=A#REF=B"))
        assertEquals("https://example.org/#page?title=1", rules.transform("https://example.org/#page?title=1"))
    }

    @Test
    fun plainTextMultiLineMessagesAndExceptionsRemainUntouched() {
        for (text in listOf("hello", "$source\n$source", "文本 $source", "$source more",
            "https://example.org/keep/?ref=1", "https://other.example/?utm_source=A", "content://example/?ref=1"
        )) {
            assertEquals(text, rules.transform(text))
        }
    }

    @Test
    fun followsOnlyHttpRedirectsAndPreservesTheDestinationEncoding() {
        val redirect = "https://example.org/go?url="
        assertEquals(clean, rules.transform(redirect + "https%3A%2F%2Fexample.org%2F%3Fok%3Da%2526b"))
        assertEquals(clean, rules.transform(redirect + clean))
        assertEquals(redirect + "tel%3A123", rules.transform(redirect + "tel%3A123"))
    }

    @Test
    fun malformedOrEmptyCatalogCannotReplaceInstalledRules() {
        for (json in listOf("", "{}", """{"providers":{}}""", """{"providers":{"t":{"urlPattern":"["}}}""")) {
            assertThrows(Exception::class.java) { ClearUrlsRuleFilter(json) }
        }
    }

    @Test
    fun onlyTheExpectedPluginCanSupplyRulesAndReloadCanDisableThem() {
        val pkg = ClearUrlsPluginRuntime.CURRENT_PACKAGE
        assertTrue(HostClipboardFilter.owns(pkg))
        assertTrue(HostClipboardFilter.owns("$pkg.debug"))
        assertFalse(HostClipboardFilter.owns("$pkg.other"))
        assertEquals(source, HostClipboardFilter.transform(source))
        HostClipboardFilter.replace(rules)
        assertEquals(clean, HostClipboardFilter.transform(source))
        HostClipboardFilter.replace(null)
        assertEquals(source, HostClipboardFilter.transform(source))
    }

    @Test
    fun sensitiveAndRemoteCopiesNeverReachTheAutomaticUploadCallback() {
        HostClipboardFilter.replace(rules)
        val observed = mutableListOf<String>()
        val observe: (String) -> String = {
            observed.add(it)
            it
        }
        for (remote in listOf(false, true)) {
            val sensitive = ClipboardOrigin(remote, sensitive = true)
            assertFalse(sensitive.allowAutomaticExport)
            assertEquals(source, sensitive.transform(source, observe))
        }
        val remote = ClipboardOrigin(remote = true, sensitive = false)
        assertFalse(remote.allowAutomaticExport)
        assertEquals(clean, remote.transform(source, observe))
        assertTrue(observed.isEmpty())
        val screenshot = ClipboardOrigin(remote = false, sensitive = false, fromScreenshotWatcher = true)
        assertFalse(screenshot.allowAutomaticExport)
        val uri = "content://media/external/images/media/42"
        assertEquals(uri, screenshot.transform(uri, observe))
        assertTrue(observed.isEmpty())
        val local = ClipboardOrigin(remote = false, sensitive = false)
        assertTrue(local.allowAutomaticExport)
        assertEquals(clean, local.transform(source, observe))
        assertEquals(listOf(clean), observed)
    }

    @Test
    fun concurrentFilteringNeverMixesTwoUrls() {
        val executor = Executors.newFixedThreadPool(4)
        try {
            val jobs = (0 until 200).map { n ->
                executor.submit<String> { rules.transform("$source&n=$n") }
            }
            jobs.forEachIndexed { n, result ->
                assertEquals("$clean&n=$n", result.get(10, TimeUnit.SECONDS))
            }
        } finally {
            executor.shutdownNow()
        }
    }
}
