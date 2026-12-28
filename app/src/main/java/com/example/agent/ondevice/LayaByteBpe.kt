package com.example.agent.ondevice

import android.content.Context
import org.json.JSONArray
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.util.regex.Pattern

/**
 * Unicode White_Space characters (Rust `\s`, used by HF/Rust regex). Kept as one string so the
 * regex character class and the `lstrip` matcher cannot drift apart.
 * Also embedded into a regex character class: safe because these are literal chars.
 */
private const val WS_CHARS = "\t\n\u000B\u000C\r \u0085\u00A0\u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200A\u2028\u2029\u202F\u205F\u3000"

/**
 * LayaByteBpe — on-device port of the ModernBERT byte-level BPE tokenizer used by Laya.
 *
 * Pipeline (mirrors HuggingFace `tokenizers` exactly):
 *   1. NFC normalize
 *   2. split out added tokens (leftmost-longest; `lstrip` tokens also consume preceding Unicode
 *      whitespace, which is why " [MASK]" costs one token, not two)
 *   3. GPT-2 regex pre-tokenization of every remaining segment
 *   4. byte -> unicode char mapping, BPE merges (all occurrences of the lowest-rank pair per pass)
 *   5. vocab lookup
 *
 * Parity is enforced by [com.personalagent.phoneuse.LayaTokenizerTest] against
 * app/src/test/resources/tokenizer_fixture.json (generated from the real HF tokenizer).
 */
class LayaByteBpe private constructor(
    private val vocab: HashMap<String, Int>,
    private val mergeRanks: HashMap<String, Int>,
    private val addedTokens: List<AddedToken>,
) {
    data class AddedToken(
        val id: Int,
        val content: String,
        val special: Boolean,
        val lstrip: Boolean,
        val rstrip: Boolean,
        val singleWord: Boolean,
    )

    /** Longest-first so the first match at a position is the longest one. */
    private val addedSorted: List<AddedToken> =
        addedTokens.sortedByDescending { it.content.length }

    val clsId: Int = idFor("[CLS]", 50281)
    val sepId: Int = idFor("[SEP]", 50282)
    val padId: Int = idFor("[PAD]", 50283)
    val maskId: Int = idFor("[MASK]", 50284)
    val unkId: Int = idFor("[UNK]", 50280)

    private fun idFor(content: String, fallback: Int): Int =
        addedTokens.firstOrNull { it.content == content }?.id ?: fallback

    /**
     * GPT-2 pre-tokenization pattern with EXPLICIT Unicode character classes.
     * Android's java.util.regex does NOT support Pattern.UNICODE_CHARACTER_CLASS, so `\s`/`\S`
     * are spelled out as the Unicode White_Space set (same set as Rust `\s`, used by HF).
     */
    private val preTokenPattern: Pattern = Pattern.compile(
        "'s|'t|'re|'ve|'m|'ll|'d| ?\\p{L}+| ?\\p{N}+| ?[^$WS_CHARS\\p{L}\\p{N}]+|[$WS_CHARS]+(?![^$WS_CHARS])|[$WS_CHARS]+",
    )

    /** Unicode White_Space (Rust `\s`), used by `lstrip` added-token matching. */
    private val whitespace: HashSet<Char> = HashSet(WS_CHARS.toList())

    /** bytes_to_unicode() from GPT-2 / HF ByteLevel: every byte -> one printable char. */
    private val byteToChar: CharArray = run {
        val printables = HashSet<Int>(200)
        for (b in 33..126) printables.add(b)
        for (b in 161..172) printables.add(b)
        for (b in 174..255) printables.add(b)
        val table = CharArray(256)
        for (b in printables) table[b] = b.toChar()
        var n = 0
        for (b in 0..255) {
            if (b !in printables) {
                table[b] = (256 + n).toChar()
                n++
            }
        }
        table
    }

    /**
     * Tokenize without special tokens (HF `add_special_tokens=False`).
     * @param maxLen when non-null, keep only the first maxLen tokens (HF right truncation).
     */
    fun encode(text: String, maxLen: Int? = null): List<Int> {
        val norm = Normalizer.normalize(text, Normalizer.Form.NFC)
        val out = ArrayList<Int>(32 + norm.length / 3)
        val segment = StringBuilder()
        var i = 0
        while (i < norm.length) {
            val match = matchAdded(norm, i)
            if (match != null) {
                if (segment.isNotEmpty()) {
                    encodeSegment(segment.toString(), out)
                    segment.setLength(0)
                }
                out.add(match[1])
                i = match[0]
            } else {
                segment.append(norm[i])
                i++
            }
        }
        if (segment.isNotEmpty()) encodeSegment(segment.toString(), out)
        return if (maxLen != null && out.size > maxLen) ArrayList(out.subList(0, maxLen)) else out
    }

    /** [endIndex, tokenId] of the longest added-token match at [i], or null when nothing matches. */
    private fun matchAdded(text: String, i: Int): IntArray? {
        var bestEnd = -1
        var bestId = -1
        for (t in addedSorted) {
            if (t.content.isEmpty()) continue
            if (text.startsWith(t.content, i)) {
                val end = i + t.content.length
                if (end > bestEnd) {
                    bestEnd = end
                    bestId = t.id
                }
            }
            if (t.lstrip) {
                var j = i
                while (j < text.length && text[j] in whitespace) j++
                if (text.startsWith(t.content, j)) {
                    val end = j + t.content.length
                    if (end > bestEnd) {
                        bestEnd = end
                        bestId = t.id
                    }
                }
            }
        }
        return if (bestEnd >= 0) intArrayOf(bestEnd, bestId) else null
    }

    /** Regex pre-tokenize one non-added segment, then byte-level BPE every chunk. */
    private fun encodeSegment(segment: String, out: ArrayList<Int>) {
        val matcher = preTokenPattern.matcher(segment)
        while (matcher.find()) {
            bpeEncode(matcher.group(), out)
        }
    }

    private fun bpeEncode(chunk: String, out: ArrayList<Int>) {
        val mapped = StringBuilder(chunk.length + 8)
        for (b in chunk.toByteArray(StandardCharsets.UTF_8)) {
            mapped.append(byteToChar[b.toInt() and 0xFF])
        }
        var symbols = ArrayList<String>(mapped.length)
        for (c in mapped) symbols.add(c.toString())
        while (symbols.size > 1) {
            var bestRank = Int.MAX_VALUE
            var bestA: String? = null
            var bestB: String? = null
            for (k in 0 until symbols.size - 1) {
                val rank = mergeRanks[symbols[k] + " " + symbols[k + 1]] ?: continue
                if (rank < bestRank) {
                    bestRank = rank
                    bestA = symbols[k]
                    bestB = symbols[k + 1]
                }
            }
            if (bestA == null) break
            val next = ArrayList<String>(symbols.size)
            var k = 0
            while (k < symbols.size) {
                if (k < symbols.size - 1 && symbols[k] == bestA && symbols[k + 1] == bestB) {
                    next.add(bestA + bestB)
                    k += 2
                } else {
                    next.add(symbols[k])
                    k++
                }
            }
            symbols = next
        }
        for (s in symbols) out.add(vocab[s] ?: unkId)
    }

    companion object {
        fun fromAssets(context: Context): LayaByteBpe =
            context.assets.open("laya/vocab.tsv").use { vocab ->
                context.assets.open("laya/merges.txt").use { merges ->
                    context.assets.open("laya/added.json").use { added ->
                        fromStreams(vocab, merges, added)
                    }
                }
            }

        fun fromFiles(vocab: File, merges: File, added: File): LayaByteBpe =
            fromStreams(vocab.inputStream(), merges.inputStream(), added.inputStream())

        fun fromStreams(vocabIn: InputStream, mergesIn: InputStream, addedIn: InputStream): LayaByteBpe {
            val vocab = HashMap<String, Int>(64_000)
            BufferedReader(InputStreamReader(vocabIn, StandardCharsets.UTF_8)).forEachLine { line ->
                if (line.isEmpty()) return@forEachLine
                val tab = line.indexOf('\t')
                if (tab <= 0) return@forEachLine
                vocab[line.substring(tab + 1)] = line.substring(0, tab).toInt()
            }
            val merges = HashMap<String, Int>(64_000)
            var rank = 0
            BufferedReader(InputStreamReader(mergesIn, StandardCharsets.UTF_8)).forEachLine { line ->
                if (line.isEmpty()) return@forEachLine
                val space = line.indexOf(' ')
                if (space <= 0) return@forEachLine
                merges[line] = rank++
            }
            val addedJson = JSONArray(
                BufferedReader(InputStreamReader(addedIn, StandardCharsets.UTF_8)).readText()
            )
            val added = ArrayList<AddedToken>(addedJson.length())
            for (i in 0 until addedJson.length()) {
                val o = addedJson.getJSONObject(i)
                added.add(
                    AddedToken(
                        id = o.getInt("id"),
                        content = o.getString("content"),
                        special = o.optBoolean("special", false),
                        lstrip = o.optBoolean("lstrip", false),
                        rstrip = o.optBoolean("rstrip", false),
                        singleWord = o.optBoolean("single_word", false),
                    )
                )
            }
            return LayaByteBpe(vocab, merges, added)
        }
    }
}
