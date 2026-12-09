package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Every view lookup must match the view the layout actually declares.
 *
 * A `ClassCastException: android.view.View cannot be cast to
 * android.widget.FrameLayout` is what a mismatched lookup looks like at run
 * time (the home backdrop shipped with one), and aapt2 cannot see it: the cast
 * is inserted by Kotlin's generic `findViewById`, not written in the source.
 *
 * This test does what a person auditing the app would do:
 *
 *  * read every layout in every configuration folder (`layout`, `layout-port`,
 *    any future `layout-land`) and record each `@+id` and its element type;
 *  * fail if one id is declared as two different types across those variants;
 *  * read every Kotlin source and collect each lookup whose result type is
 *    known (an explicit `findViewById<T>`, a typed declaration or assignment,
 *    or an `as T` on the result);
 *  * fail when that type cannot hold the declared view;
 *  * fail when a `R.id` the app asks for is declared in no layout at all.
 *
 * Includes are followed for the id an `<include>` overrides. The known
 * hierarchy is the framework plus this app's own view, and is deliberately
 * small: a type it does not know fails rather than passing by accident, which
 * is what makes a new widget a reviewable change instead of a silent risk.
 */
class LayoutLookupAuditTest {

    private val app: File = listOf(
        File("."),
        File("android/app"),
    ).firstOrNull { File(it, "src/main/res").isDirectory }
        ?: error("cannot find android/app from ${File(".").absolutePath}")

    private val res = File(app, "src/main/res")
    private val sources = File(app, "src/main/java")

    private val androidNamespace = "http://schemas.android.com/apk/res/android"

    /** Element type of every layout root, by layout name (no folder, no .xml). */
    private val layoutRoots: Map<String, String> = layoutFiles().associate { file ->
        file.nameWithoutExtension to root(file).tagName
    }

    /** id -> element type -> the layout files that declare it. */
    private val declarations: Map<String, Map<String, List<String>>> = run {
        val result = LinkedHashMap<String, MutableMap<String, MutableList<String>>>()
        fun record(id: String, type: String, file: String) {
            result.getOrPut(id) { LinkedHashMap() }
                .getOrPut(type) { ArrayList() }
                .add(file)
        }
        for (file in layoutFiles()) {
            fun walk(element: Element) {
                val declared = element.getAttributeNS(androidNamespace, "id")
                val id = declared.removePrefix("@+id/")
                if (id.isNotEmpty() && id != declared) record(id, element.tagName, file.name)
                if (element.tagName == "include") {
                    // An include's own id becomes the type of the included root.
                    val layout = element.getAttribute("layout").substringAfter('/')
                    val included = layoutRoots[layout]
                    val override = declared.removePrefix("@+id/")
                    if (included != null && override.isNotEmpty() && override != declared) {
                        record(override, included, file.name)
                    }
                }
                for (i in 0 until element.childNodes.length) {
                    (element.childNodes.item(i) as? Element)?.let(::walk)
                }
            }
            walk(root(file))
        }
        val frozen = LinkedHashMap<String, Map<String, List<String>>>()
        for ((id, types) in result) {
            frozen[id] = types.mapValues { it.value.toList() }
        }
        frozen
    }

    private fun layoutFiles(): List<File> =
        res.listFiles { file -> file.isDirectory && file.name.startsWith("layout") }
            .orEmpty()
            .flatMap { dir -> dir.listFiles { file -> file.extension == "xml" }.orEmpty().sorted() }

    private fun root(file: File): Element {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    /** Simple class name -> its superclass' simple name, for the types in use. */
    private val parents = mapOf(
        "ViewGroup" to "View",
        "FrameLayout" to "ViewGroup",
        "LinearLayout" to "ViewGroup",
        "RadioGroup" to "LinearLayout",
        "ListView" to "ViewGroup",
        "ScrollView" to "FrameLayout",
        "HorizontalScrollView" to "FrameLayout",
        "TextView" to "View",
        "Button" to "TextView",
        "CheckBox" to "Button",
        "RadioButton" to "Button",
        "Switch" to "Button",
        "SwitchCompat" to "Button",
        "EditText" to "TextView",
        "ImageView" to "View",
        "ImageButton" to "ImageView",
        "ProgressBar" to "View",
        "SeekBar" to "ProgressBar",
        "SurfaceView" to "View",
        "VideoView" to "View",
        "Space" to "View",
        "LeftStickPreviewView" to "View",
    )

    private fun simple(type: String): String = type.substringAfterLast('.')

    /** True when a view of [tag] can be assigned to [expected]. */
    private fun canHold(tag: String, expected: String): Boolean {
        var current: String? = simple(tag)
        val wanted = simple(expected)
        while (current != null) {
            if (current == wanted) return true
            current = parents[current]
        }
        return wanted == "View" || wanted == "Any"
    }

    private class Lookup(val id: String, val expected: String, val file: File, val line: Int)

    private fun lookups(): List<Lookup> {
        val found = ArrayList<Lookup>()
        val explicit = Regex(
            """findViewById\s*<\s*([\w.]+)\s*>\s*\(\s*(?<!android\.)R\.id\.(\w+)""",
        )
        val typedDeclaration = Regex(
            """(?:lateinit\s+var|val|var)\s+\w+\s*:\s*([\w.]+)\s*=\s*findViewById\s*\(\s*(?<!android\.)R\.id\.(\w+)""",
        )
        val cast = Regex(
            """findViewById\s*\(\s*(?<!android\.)R\.id\.(\w+)\s*\)\s*as\s+([\w.]+)""",
        )
        val assignment = Regex("""(\w+)\s*=\s*findViewById\s*\(\s*(?<!android\.)R\.id\.(\w+)""")
        val field = Regex("""(?:lateinit\s+var|val|var)\s+(\w+)\s*:\s*([\w.]+)""")

        for (file in sources.walkTopDown().filter { it.extension == "kt" }) {
            val text = file.readText()
            fun line(at: Int) = text.substring(0, at).count { it == '\n' } + 1
            val fields = field.findAll(text).associate { it.groupValues[1] to it.groupValues[2] }
            explicit.findAll(text).forEach {
                found += Lookup(it.groupValues[2], it.groupValues[1], file, line(it.range.first))
            }
            typedDeclaration.findAll(text).forEach {
                found += Lookup(it.groupValues[2], it.groupValues[1], file, line(it.range.first))
            }
            cast.findAll(text).forEach {
                found += Lookup(it.groupValues[1], it.groupValues[2], file, line(it.range.first))
            }
            assignment.findAll(text).forEach { match ->
                val type = fields[match.groupValues[1]] ?: return@forEach
                found += Lookup(match.groupValues[2], type, file, line(match.range.first))
            }
        }
        return found
    }

    @Test
    fun everyLayoutVariantDeclaresEachIdAsOneType() {
        val conflicts = declarations
            .filterValues { it.size > 1 }
            .map { (id, types) -> "$id -> $types" }
            .sorted()
        assertTrue(
            "the same id is declared as different view types across layouts: $conflicts",
            conflicts.isEmpty(),
        )
    }

    @Test
    fun everyTypedLookupMatchesTheViewTheLayoutDeclares() {
        val broken = lookups().mapNotNull { lookup ->
            val declared = declarations[lookup.id]
                ?: return@mapNotNull "${lookup.file.name}:${lookup.line} asks for ${lookup.id}, " +
                    "which no layout declares"
            val types = declared.keys
            if (types.any { canHold(it, lookup.expected) }) null
            else "${lookup.file.name}:${lookup.line} expects ${lookup.expected} for " +
                "${lookup.id}, but the layout declares ${types.joinToString()} in " +
                declared.values.flatten().distinct().joinToString()
        }
        assertTrue(
            "findViewById type mismatches:\n" + broken.joinToString("\n"),
            broken.isEmpty(),
        )
    }

    @Test
    fun everyIdTheAppAsksForIsDeclaredInALayout() {
        val used = HashMap<String, MutableList<String>>()
        val reference = Regex("""(?<!android\.)R\.id\.(\w+)""")
        for (file in sources.walkTopDown().filter { it.extension == "kt" }) {
            val text = file.readText()
            reference.findAll(text).forEach {
                used.getOrPut(it.groupValues[1]) { ArrayList() }.add(file.name)
            }
        }
        val missing = used.filterKeys { it !in declarations }.map { (id, files) ->
            "$id (${files.distinct().sorted().joinToString()})"
        }.sorted()
        assertTrue("ids used by the app but declared in no layout: $missing", missing.isEmpty())
    }

    /** One lookup must be present; a broken scan that finds nothing would pass. */
    @Test
    fun theAuditActuallySeesTheApp() {
        assertTrue("no layouts found under $res", declarations.size > 100)
        assertEquals("the home backdrop must stay a FrameLayout", setOf("FrameLayout"),
            declarations["home_backdrop"]?.keys)
        assertTrue("no typed lookups found under $sources", lookups().size > 150)
    }
}
