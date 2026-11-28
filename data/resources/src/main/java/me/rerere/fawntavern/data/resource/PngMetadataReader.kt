package me.rerere.fawntavern.data.resource

import java.io.ByteArrayOutputStream
import android.util.Base64
import java.util.zip.Inflater
import org.json.JSONObject

/**
 * PNG 元数据读取（公共工具）。
 *
 * SillyTavern 把角色卡 / 世界书塞进 PNG 的文本块里：
 * - `tEXt`：keyword\0text（text 是 base64 的 JSON）
 * - `zTXt`：keyword\0压缩方式\0压缩数据（deflate）
 * - `iTXt`：keyword\0压缩标志\0压缩方式\0语言\0转写关键字\0text
 *
 * 角色卡用 `chara`（V2）/ `ccv3`（V3）；世界书 PNG 常见 `chara` 里带 `character_book`，
 * 也有单独用 `worldbook` / `character_book` 之类的关键字。
 *
 * 抽出来给角色卡与世界书共用，避免两处各写一份 PNG 解析（历史上两边行为不一致）。
 */
object PngMetadataReader {

    /** PNG 签名 */
    private val SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    /** 角色卡关键字（V2 / V3） */
    const val KEY_CHARA = "chara"
    const val KEY_CCV3 = "ccv3"

    fun isPng(bytes: ByteArray): Boolean =
        bytes.size >= SIGNATURE.size && SIGNATURE.indices.all { bytes[it] == SIGNATURE[it] }

    /**
     * 读出 PNG 里所有文本块的 keyword → text（未解码 base64）。
     * 非 PNG 或没有文本块时返回空表。
     */
    fun readTexts(bytes: ByteArray): Map<String, String> {
        if (!isPng(bytes)) return emptyMap()
        val out = LinkedHashMap<String, String>()
        var pos = 8 // 跳过签名
        while (pos + 12 <= bytes.size) {
            val len = readInt32BE(bytes, pos)
            val type = String(bytes, pos + 4, 4, Charsets.US_ASCII)
            val dataStart = pos + 8
            if (len < 0 || dataStart + len > bytes.size) break
            when (type) {
                "tEXt" -> {
                    val nullIdx = findNull(bytes, dataStart, len)
                    if (nullIdx > dataStart) {
                        val keyword = String(bytes, dataStart, nullIdx - dataStart, Charsets.ISO_8859_1)
                        val textStart = nullIdx + 1
                        val textLen = (dataStart + len) - textStart
                        if (textLen > 0) {
                            out[keyword] = String(bytes, textStart, textLen, Charsets.ISO_8859_1).trim()
                        }
                    }
                }
                "zTXt" -> {
                    // keyword\0压缩方式\0压缩数据
                    val kwEnd = findNull(bytes, dataStart, len)
                    if (kwEnd > dataStart) {
                        val keyword = String(bytes, dataStart, kwEnd - dataStart, Charsets.ISO_8859_1)
                        val compStart = kwEnd + 2
                        val compLen = (dataStart + len) - compStart
                        if (compLen > 0) {
                            inflate(bytes, compStart, compLen)?.let { out[keyword] = it.trim() }
                        }
                    }
                }
                "iTXt" -> {
                    // keyword\0压缩标志\0压缩方式\0语言\0转写关键字\0text
                    val kwEnd = findNull(bytes, dataStart, len)
                    if (kwEnd > dataStart) {
                        val keyword = String(bytes, dataStart, kwEnd - dataStart, Charsets.ISO_8859_1)
                        // 跳过 压缩标志(1) + 压缩方式(1) + 语言(\0) + 转写关键字(\0)
                        var p = kwEnd + 1
                        val compressed = bytes.getOrNull(p)?.toInt()?.and(0xFF) == 1
                        p += 1
                        p = findNull(bytes, p, dataStart + len - p) + 1 // 压缩方式
                        p = findNull(bytes, p, dataStart + len - p) + 1 // 语言
                        p = findNull(bytes, p, dataStart + len - p) + 1 // 转写关键字
                        val textLen = (dataStart + len) - p
                        if (textLen > 0) {
                            if (compressed) {
                                inflate(bytes, p, textLen)?.let { out[keyword] = it.trim() }
                            } else {
                                out[keyword] = String(bytes, p, textLen, Charsets.UTF_8).trim()
                            }
                        }
                    }
                }
            }
            pos = dataStart + len + 4 // +4 为 CRC
        }
        return out
    }

    /** 解 base64 文本块并校验是 JSON；失败返回 null。 */
    fun decodeJsonText(text: String): String? = try {
        String(Base64.decode(text.trim(), Base64.DEFAULT)).also { JSONObject(it) }
    } catch (_: Exception) {
        null
    }

    /**
     * 从 PNG 文本块里找角色卡 JSON：`ccv3` 优先，其次 `chara`。
     * 返回解码后的 JSON 文本。
     */
    fun readCardJson(bytes: ByteArray): String? {
        val texts = readTexts(bytes)
        return decodeJsonText(texts[KEY_CCV3] ?: return decodeJsonText(texts[KEY_CHARA] ?: return null))
    }

    /**
     * 从任意容器（PNG 或纯 JSON）里提取世界书 JSON。
     *
     * 支持三种来源：
     * 1. PNG 的 `chara`/`ccv3` 文本块里的 `character_book`（角色卡 PNG 内嵌世界书）
     * 2. PNG 里其它关键字（`worldbook` / `character_book` / `wb` 等）直接就是世界书 JSON
     * 3. 纯 JSON 文件：本身就是世界书，或含 `character_book`
     *
     * 返回的是**世界书对象**的 JSON 文本（可直接喂 [WorldBookParser]）。
     */
    fun extractWorldBookJson(bytes: ByteArray): String? {
        // 1) 纯 JSON
        if (!isPng(bytes)) {
            val text = String(bytes, Charsets.UTF_8).trim()
            val json = try { JSONObject(text) } catch (_: Exception) { return null }
            return worldBookFrom(json)?.toString()
        }
        // 2) PNG：先找角色卡里的 character_book
        val texts = readTexts(bytes)
        val cardText = texts[KEY_CCV3] ?: texts[KEY_CHARA]
        if (cardText != null) {
            decodeJsonText(cardText)?.let { cardJson ->
                try {
                    val card = JSONObject(cardJson)
                    worldBookFrom(card)?.let { return it.toString() }
                } catch (_: Exception) {
                    // 落到下面的其它关键字
                }
            }
        }
        // 3) PNG：其它关键字直接是世界书
        for ((keyword, value) in texts) {
            if (keyword == KEY_CHARA || keyword == KEY_CCV3) continue
            decodeJsonText(value)?.let { jsonText ->
                try {
                    val json = JSONObject(jsonText)
                    worldBookFrom(json)?.let { return it.toString() }
                } catch (_: Exception) {
                    // 忽略不是 JSON 的文本块
                }
            }
        }
        return null
    }

    /**
     * 从一个 JSON 对象里找出世界书部分：
     * - 顶层就有 `entries` → 本身就是世界书
     * - 有 `character_book` → 那是内嵌世界书
     * - 有 `data.character_book` → 角色卡 V3 的内嵌世界书
     */
    private fun worldBookFrom(json: JSONObject): JSONObject? {
        json.optJSONObject("character_book")?.let { return it }
        json.optJSONObject("data")?.optJSONObject("character_book")?.let { return it }
        if (json.has("entries")) return json
        return null
    }

    private fun inflate(bytes: ByteArray, offset: Int, length: Int): String? = try {
        val inflater = Inflater()
        inflater.setInput(bytes, offset, length)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        inflater.end()
        String(out.toByteArray(), Charsets.ISO_8859_1)
    } catch (_: Exception) {
        null
    }

    private fun readInt32BE(bytes: ByteArray, pos: Int): Int =
        ((bytes[pos].toInt() and 0xFF) shl 24) or
            ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
            ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
            (bytes[pos + 3].toInt() and 0xFF)

    private fun findNull(bytes: ByteArray, start: Int, len: Int): Int {
        val end = (start + len).coerceAtMost(bytes.size)
        var i = start.coerceAtLeast(0)
        while (i < end) {
            if (bytes[i] == 0.toByte()) return i
            i++
        }
        return -1
    }
}
