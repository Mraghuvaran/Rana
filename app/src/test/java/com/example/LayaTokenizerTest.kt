package com.example

import com.example.agent.ondevice.LayaByteBpe
import com.example.agent.ondevice.LayaTokenizer
import com.example.agent.ondevice.PhoneQuestion
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Token-for-token parity of the Kotlin port against the real HuggingFace pipeline.
 * The fixture is generated from the reference HuggingFace tokenizer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LayaTokenizerTest {

    private lateinit var bpe: LayaByteBpe
    private lateinit var tok: LayaTokenizer
    private lateinit var fixture: JSONObject

    @Before
    fun setUp() {
        val assets = findAssetsDir()
        bpe = LayaByteBpe.fromFiles(
            File(assets, "vocab.tsv"),
            File(assets, "merges.txt"),
            File(assets, "added.json"),
        )
        tok = LayaTokenizer(bpe)
        val stream = javaClass.getResourceAsStream("/tokenizer_fixture.json")
            ?: javaClass.classLoader?.getResourceAsStream("tokenizer_fixture.json")
            ?: listOf(
                File("src/test/resources/tokenizer_fixture.json"),
                File("app/src/test/resources/tokenizer_fixture.json"),
                File("/home/tictac/personal-phone-agent/apk_build/PhoneAgentApp/app/src/test/resources/tokenizer_fixture.json")
            ).firstOrNull { it.exists() }?.inputStream()
            ?: error("tokenizer_fixture.json not found")
        fixture = JSONObject(stream.readBytes().toString(Charsets.UTF_8))
    }

    @Test
    fun specialIdsMatch() {
        val meta = fixture.getJSONObject("meta")
        assertEquals(meta.getInt("clsId"), bpe.clsId)
        assertEquals(meta.getInt("sepId"), bpe.sepId)
        assertEquals(meta.getInt("padId"), bpe.padId)
        assertEquals(meta.getInt("maskId"), bpe.maskId)
        assertEquals(meta.getInt("unkId"), bpe.unkId)
        assertEquals(meta.getInt("clsId"), tok.clsId)
        assertEquals(meta.getInt("maskId"), tok.maskId)
    }

    @Test
    fun textsMatchHfTokenizer() {
        val cases = fixture.getJSONArray("texts")
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val text = case.getString("text")
            assertEquals("text case $i (${text.take(80)})", ints(case.getJSONArray("ids")), bpe.encode(text))
        }
        assertTrue("expected >90 text cases", cases.length() > 90)
    }

    @Test
    fun truncationMatchesHfTokenizer() {
        val cases = fixture.getJSONArray("trunc48")
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val text = case.getString("text")
            assertEquals("trunc case $i (${text.take(80)})", ints(case.getJSONArray("ids")), bpe.encode(text, maxLen = 48))
        }
        assertEquals(41, cases.length())
    }

    @Test
    fun sequencesMatchPythonBuilder() {
        val cases = fixture.getJSONArray("sequences")
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val q = PhoneQuestion(
                id = "q$i",
                typeId = typeId(case.getString("type")),
                typeName = case.getString("type"),
                instruction = case.getJSONObject("question").getString("instructions"),
                options = strings(case.getJSONArray("options")),
            )
            val (ids, markers) = tok.buildSequence(case.getString("state"), q, 512)
            assertEquals("sequence $i ids", longs(case.getJSONArray("ids")), ids)
            assertEquals("sequence $i markers", ints(case.getJSONArray("markers")), markers)
        }
        assertEquals(200, cases.length())
    }

    @Test
    fun questionTemplateMatchesRuntimeServer() {
        val template = fixture.getJSONObject("template")
        assertEquals(5, template.length())
        for (question in com.example.agent.ondevice.LayaQuestions.ALL) {
            val expected = template.getJSONObject(question.id)
            assertEquals("${question.id} type", expected.getString("type"), question.typeName)
            assertEquals("${question.id} instructions", expected.getString("instructions"), question.instruction)
            assertEquals("${question.id} options", strings(expected.getJSONArray("options")), question.options)
        }
    }

    private fun ints(array: JSONArray): List<Int> = List(array.length()) { array.getInt(it) }

    private fun longs(array: JSONArray): List<Long> = List(array.length()) { array.getLong(it) }

    private fun strings(array: JSONArray): List<String> = List(array.length()) { array.getString(it) }

    private fun typeId(typeName: String): Int = when (typeName) {
        "choice" -> 0
        "score" -> 1
        "noul" -> 2
        else -> error("unknown question type $typeName")
    }

    private fun findAssetsDir(): File =
        listOf(
            File("src/main/assets/laya"),
            File("app/src/main/assets/laya"),
            File("apk_build/PhoneAgentApp/app/src/main/assets/laya"),
            File("/home/tictac/personal-phone-agent/apk_build/PhoneAgentApp/app/src/main/assets/laya"),
        ).firstOrNull { it.isDirectory } ?: error("laya assets dir not found (cwd=${File(".").absolutePath})")
}
