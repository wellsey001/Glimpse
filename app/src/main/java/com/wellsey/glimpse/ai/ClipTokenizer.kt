package com.wellsey.glimpse.ai

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** CLIP's byte-level BPE tokenizer, read from a Hugging Face tokenizer.json. */
class ClipTokenizer(file: File) {
    private val vocab = HashMap<String, Int>(60_000)
    private val ranks = HashMap<String, Int>(60_000)
    private val byteChar = CharArray(256)
    private val cache = HashMap<String, List<String>>()
    private val bos: Int
    private val eos: Int

    init {
        val root = JSONObject(file.readText())
        val model = root.getJSONObject("model")
        val v = model.getJSONObject("vocab")
        for (k in v.keys()) vocab[k] = v.getInt(k)
        val merges = model.getJSONArray("merges")
        for (i in 0 until merges.length()) {
            val m = merges.get(i)
            val key = if (m is JSONArray) m.getString(0) + " " + m.getString(1) else m.toString()
            ranks[key] = i
        }
        bos = vocab["<|startoftext|>"] ?: 49406
        eos = vocab["<|endoftext|>"] ?: 49407

        // GPT-2 style mapping of bytes to printable characters.
        val bs = ArrayList<Int>()
        bs += ('!'.code..'~'.code); bs += ('¡'.code..'¬'.code); bs += ('®'.code..'ÿ'.code)
        val cs = ArrayList(bs)
        var n = 0
        for (b in 0 until 256) if (b !in bs) { bs += b; cs += 256 + n; n++ }
        for (i in bs.indices) byteChar[bs[i]] = cs[i].toChar()
    }

    private val pattern = Regex(
        "<\\|startoftext\\|>|<\\|endoftext\\|>|'s|'t|'re|'ve|'m|'ll|'d|[\\p{L}]+|[\\p{N}]|[^\\s\\p{L}\\p{N}]+",
        RegexOption.IGNORE_CASE,
    )

    /** Token ids, padded to [length] with 0 (CLIP's "!" pad token). */
    fun encode(text: String, length: Int = 77): LongArray {
        val clean = text.trim().replace(Regex("\\s+"), " ").lowercase()
        val ids = ArrayList<Int>()
        ids += bos
        for (m in pattern.findAll(clean)) {
            val word = m.value.toByteArray(Charsets.UTF_8).map { byteChar[it.toInt() and 0xff] }.joinToString("")
            for (piece in bpe(word)) ids += vocab[piece] ?: continue
        }
        val body = ids.take(length - 1).toMutableList()
        body += eos
        val out = LongArray(length)
        for (i in body.indices) out[i] = body[i].toLong()
        return out
    }

    private fun bpe(token: String): List<String> {
        cache[token]?.let { return it }
        var word = token.map { it.toString() }.toMutableList()
        if (word.isEmpty()) return emptyList()
        word[word.lastIndex] = word.last() + "</w>"
        while (word.size > 1) {
            var best = -1
            var bestRank = Int.MAX_VALUE
            for (i in 0 until word.size - 1) {
                val r = ranks[word[i] + " " + word[i + 1]] ?: continue
                if (r < bestRank) { bestRank = r; best = i }
            }
            if (best < 0) break
            val a = word[best]; val b = word[best + 1]
            val next = ArrayList<String>(word.size)
            var i = 0
            while (i < word.size) {
                if (i < word.size - 1 && word[i] == a && word[i + 1] == b) { next += a + b; i += 2 }
                else { next += word[i]; i++ }
            }
            word = next
        }
        if (cache.size < 5000) cache[token] = word
        return word
    }
}
