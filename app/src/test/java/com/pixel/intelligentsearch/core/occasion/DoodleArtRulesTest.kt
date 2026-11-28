package com.pixel.intelligentsearch.core.occasion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.math.BigInteger
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Rules every doodle's animated vector must follow. The launcher plays them on its render thread, where an animation
 * of a property a shape doesn't have is not skipped but crashes the launcher, and a keyframed pathData morph freezes
 * silently on RenderThread even when Robolectric's UI-thread path plays it, so these are checked for every doodle
 * rather than trusted.
 */
class DoodleArtRulesTest {

    private val drawables = File("src/main/res/drawable").listFiles { f -> f.name.startsWith("doodle_") }!!.sortedBy { it.name }

    private fun parse(file: File): Element =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file).documentElement

    private fun Element.attr(name: String): String? = getAttributeNS(ANDROID, name).takeIf { it.isNotEmpty() }

    private fun Element.descendants(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    @Test
    fun everyOccasionHasItsArt() {
        assertEquals(Occasion.entries.size, drawables.size)
        for (file in File("src/main/res/layout").listFiles { f -> f.name.startsWith("doodle_") }!!) {
            assertTrue(file.name, file.readText().contains("@drawable/${file.nameWithoutExtension}\""))
        }
    }

    @Test
    fun animationsOnlyTouchWhatTheirShapesHave() {
        for (file in drawables) {
            val root = parse(file)
            val named = HashMap<String, String>()
            for (tag in listOf("group", "path", "clip-path")) {
                for (element in root.descendants(tag)) {
                    val name = element.attr("name") ?: continue
                    assertTrue("${file.name}: '$name' is used twice", named.put(name, tag) == null)
                }
            }
            val targets = root.descendants("target")
            assertTrue("${file.name} has no animation", targets.isNotEmpty())
            for (target in targets) {
                val name = target.attr("name")!!
                val tag = named[name] ?: error("${file.name}: target '$name' names nothing")
                for (animator in target.descendants("objectAnimator")) {
                    val properties = listOfNotNull(animator.attr("propertyName")) +
                        animator.descendants("propertyValuesHolder").map { it.attr("propertyName")!! }
                    for (property in properties) {
                        assertTrue("${file.name}: a $tag can't animate $property ('$name')", property in ALLOWED.getValue(tag))
                    }
                    assertEquals("${file.name}: '$name' must loop", "infinite", animator.attr("repeatCount"))
                    for (holder in animator.descendants("propertyValuesHolder")) {
                        val fractions = holder.descendants("keyframe").map { it.attr("fraction")!!.toFloat() }
                        assertTrue("${file.name}: '$name' keyframes out of order", fractions == fractions.sorted())
                        assertTrue("${file.name}: '$name' keyframes outside 0..1", fractions.all { it in 0f..1f })
                    }
                }
            }
        }
    }

    /**
     * RenderThread's VectorDrawableAnimatorRT.createRTAnimatorForPath only forwards the first and last PathData of a
     * keyframed holder, so a seamless loop (start == end) freezes silently on real launchers. Keep every pathData
     * animation (on both path and clip-path) as a 2-state valueFrom/valueTo morph with valueType="pathType".
     */
    @Test
    fun pathDataIsOnlyAMorphBetweenTwoStates() {
        for (file in drawables) {
            val root = parse(file)
            for (holder in root.descendants("propertyValuesHolder")) {
                assertFalse(
                    "${file.name}: keyframed pathData freezes on RenderThread; use 2-state valueFrom/valueTo",
                    holder.attr("propertyName") == "pathData"
                )
            }
            for (animator in root.descendants("objectAnimator").filter { it.attr("propertyName") == "pathData" }) {
                assertNotNull("${file.name}: pathData animator missing valueFrom", animator.attr("valueFrom"))
                assertNotNull("${file.name}: pathData animator missing valueTo", animator.attr("valueTo"))
                assertEquals("${file.name}: pathData animator must use pathType", "pathType", animator.attr("valueType"))
            }
        }
    }

    @Test
    fun morphingPathsHaveMatchingCommands() {
        for (file in drawables) {
            for (animator in parse(file).descendants("objectAnimator").filter { it.attr("propertyName") == "pathData" }) {
                val from = pathSignature(animator.attr("valueFrom")!!)
                val to = pathSignature(animator.attr("valueTo")!!)
                assertEquals("${file.name}: path morph shapes differ", from, to)
            }
        }
    }

    /**
     * Every doodle shares one master clock of at most 12 s so secondary motions land on the main beats and the 12 s
     * pill bounds check sees a full cycle.
     */
    @Test
    fun everyDoodleLoopsWithinTwelveSeconds() {
        val longLoops = mutableMapOf<String, BigInteger>()
        for (file in drawables) {
            var loop = BigInteger.ONE
            for (animator in parse(file).descendants("objectAnimator")) {
                val duration = animator.attr("duration")!!.toLong()
                val period = BigInteger.valueOf(if (animator.attr("repeatMode") == "reverse") duration * 2 else duration)
                loop = lcm(loop, period)
            }
            if (loop > MAX_LOOP_MS) longLoops[file.name] = loop
        }
        assertTrue("Doodles exceeding 12 s loop: $longLoops", longLoops.isEmpty())
    }

    private fun lcm(a: BigInteger, b: BigInteger): BigInteger = a.divide(a.gcd(b)).multiply(b)

    /** Command letters paired with their coordinate-argument count, ignoring scientific notation exponents. */
    private fun pathSignature(path: String): List<Pair<Char, Int>> =
        PATH_COMMAND.findAll(path).map { match ->
            val cmd = match.groupValues[1][0]
            val argCount = PATH_NUMBER.findAll(match.groupValues[2]).count()
            cmd to argCount
        }.toList()

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
        val MAX_LOOP_MS: BigInteger = BigInteger.valueOf(12_000L)
        val PATH_COMMAND = Regex("""([MmZzLlHhVvCcSsQqTtAa])([^MmZzLlHhVvCcSsQqTtAa]*)""")
        val PATH_NUMBER = Regex("""[+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?""")
        val ALLOWED = mapOf(
            "group" to setOf("rotation", "pivotX", "pivotY", "scaleX", "scaleY", "translateX", "translateY"),
            "path" to setOf(
                "pathData", "fillColor", "strokeColor", "fillAlpha", "strokeAlpha", "strokeWidth",
                "trimPathStart", "trimPathEnd", "trimPathOffset"
            ),
            "clip-path" to setOf("pathData")
        )
    }
}
