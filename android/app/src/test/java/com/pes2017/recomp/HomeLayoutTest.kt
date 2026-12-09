package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The home screen's backdrop must be the container LauncherBackground is given.
 *
 * [LauncherBackground.attach] takes a `FrameLayout` and adds the gradient -- or
 * the clip the player picked -- as its children. `HomeActivity.onCreate` passes
 * `findViewById(R.id.home_backdrop)`, and Kotlin's generic findViewById inserts
 * the cast to the parameter type. When the layout declared that view as a plain
 * `<View>`, every create of HomeActivity died before its page existed with
 *
 *   java.lang.ClassCastException: android.view.View cannot be cast to
 *   android.widget.FrameLayout
 *
 * which is what "Return to Main Menu" hit. aapt2 cannot see the mistake and no
 * JVM test inflated the layout, so it shipped. This reads the shipped XML and
 * fails if the backdrop stops being a FrameLayout again.
 */
class HomeLayoutTest {

    private val res: File = listOf(
        File("src/main/res"),
        File("android/app/src/main/res"),
    ).firstOrNull { it.isDirectory }
        ?: error("cannot find the app's res directory from ${File(".").absolutePath}")

    private val androidNamespace = "http://schemas.android.com/apk/res/android"

    private fun elementsNamed(tag: String): List<Element> {
        val file = File(res, "layout/$tag")
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val document = factory.newDocumentBuilder().parse(file)
        val all = document.getElementsByTagName("*")
        return (0 until all.length).mapNotNull { all.item(it) as? Element }
    }

    @Test
    fun theBackdropIsAFrameLayoutSoTheBackgroundCanAttach() {
        val backdrop = elementsNamed("activity_home.xml")
            .filter { it.getAttributeNS(androidNamespace, "id") == "@+id/home_backdrop" }
        assertEquals("activity_home.xml must declare @id/home_backdrop once", 1, backdrop.size)
        assertEquals(
            "LauncherBackground.attach takes a FrameLayout; a plain View here crashes " +
                "HomeActivity with ClassCastException",
            "FrameLayout",
            backdrop.single().tagName,
        )
    }

    /**
     * The other half of the same contract: the id HomeActivity asks for must
     * exist at all. A rename on either side would otherwise be an empty-view
     * crash rather than this test's clear message.
     */
    @Test
    fun theBackdropTheHomeScreenAttachesToIsDeclared() {
        assertNotNull(
            "@id/home_backdrop is missing from activity_home.xml",
            elementsNamed("activity_home.xml")
                .firstOrNull { it.getAttributeNS(androidNamespace, "id") == "@+id/home_backdrop" },
        )
    }
}
