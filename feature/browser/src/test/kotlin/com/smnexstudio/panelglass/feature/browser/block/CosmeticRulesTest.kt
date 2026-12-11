package com.smnexstudio.panelglass.feature.browser.block

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The element-hiding half of the lists: `##` rules become one stylesheet, and nothing that is not plain CSS, not
 * generic, or that would hide the whole page ever reaches it. Plain JVM (no Android types), like the matcher it feeds.
 */
class CosmeticRulesTest {
    private val list = CosmeticRules.parse(
        """
        ! EasyList / AdGuard style header
        [Adblock Plus 2.0]
        ##.ad-banner
        ###AD_160
        ##.promo-box:not(.site-own)
        example.com##.only-on-example
        *.example.org##.only-on-example-org
        ##+js(nowebrtc)
        ##.styled:style(display:none)
        ##.asked:contains(Sponsored)
        ##.parent:has(> a.ad)
        ##div
        ##*
        ##.allowed
        #@#.allowed
        """.trimIndent(),
    )

    @Test fun genericRulesBecomeOneStylesheet() {
        val css = list.cssFor("read.example")
        assertTrue(css.contains(".ad-banner"))
        assertTrue(css.contains("#AD_160"))
        assertTrue(css.contains("display:none!important"))
        assertFalse("a rule written for one site is not applied everywhere", css.contains(".only-on-example"))
    }

    @Test fun aRuleWrittenForASiteAppliesOnThatSiteAndItsSubdomains() {
        assertTrue(list.cssFor("example.com").contains(".only-on-example"))
        assertTrue(list.cssFor("www.example.com").contains(".only-on-example"))
        assertTrue(list.cssFor("read.example.org").contains(".only-on-example-org"))
        assertFalse("a host that merely ends in the same letters is not that site", list.cssFor("notexample.com").contains(".only-on-example"))
    }

    @Test fun scriptletsExtendedCssAndJQuerySelectorsNeverReachTheSheet() {
        val css = list.cssFor("read.example")
        for (bad in listOf("nowebrtc", ":style(", ":contains(", ":has(")) assertFalse(bad, css.contains(bad))
    }

    @Test fun aBareElementOrUniversalSelectorIsRefused() {
        val css = list.cssFor("read.example")
        assertFalse("##div would hide the whole page", css.contains("div"))
        assertFalse(css.contains("*"))
    }

    @Test fun aGenericExceptionRemovesTheSelectorItExcuses() {
        assertFalse(list.cssFor("read.example").contains(".allowed"))
    }

    @Test fun theSheetIsSplitSoOneBadSelectorCannotDropTheRest() {
        val many = CosmeticRules.parse((1..1_000).joinToString("\n") { "##.ad-$it" })
        assertTrue("one rule is lost whole to a single selector the page refuses", many.cssFor("read.example").count { it == '}' } > 1)
    }

    @Test fun theInjectedScriptCarriesTheSheetAsOneJavaScriptString() {
        val script = CosmeticRules.scriptFor(".a\"b\n.c{color:red}")
        assertFalse("a raw newline would end the statement", script.contains("\n"))
        assertTrue(script.contains("\\\""))
        assertTrue(script.contains("\\n"))
        assertTrue(script.contains("__mt_ads"))
    }
}
