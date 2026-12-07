package dev.frost819.newbv.biliapi.util

/**
 * 从用户输入中识别视频 ID（BV 号 / AV 号 / 视频链接）。
 *
 * 用于搜索框的「按 ID 直达」：用户直接粘贴 BV 号、AV 号或视频链接时跳过搜索，
 * 直接打开对应视频详情页。
 *
 * 识别规则尽量宽松但避免误判——普通搜索词（如 "BV"、"av 画质"、纯数字）
 * 不会被当作视频 ID，以免把想搜索内容的用户送去错误的详情页。
 */
object VideoIdParser {
    /** BV 号固定长度：`BV` + 10 位，共 12 个字符。 */
    private const val BVID_LENGTH = 12

    /** BV 号正文使用的字符集（Base58，去除 0/O/I/l 等易混字符）。 */
    private const val BVID_ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"

    /** 链接形式：`https://www.bilibili.com/video/BV1xx411c7mD`（允许带参数与 `?p=`）。 */
    private val linkBvidRegex = Regex("""bilibili\.com/video/(BV[0-9A-Za-z]{10})""", RegexOption.IGNORE_CASE)

    /** 链接形式：`https://www.bilibili.com/video/av170001`。 */
    private val linkAvRegex = Regex("""bilibili\.com/video/av(\d+)""", RegexOption.IGNORE_CASE)

    /** 纯 BV 号，允许包含少量空白（用户常从别处复制粘贴）。 */
    private val bvidRegex = Regex("""^\s*(BV[0-9A-Za-z]{10})\s*$""", RegexOption.IGNORE_CASE)

    /** 纯 AV 号：`av170001` 或 `AV170001`，不匹配裸数字（裸数字可能是想搜关键词）。 */
    private val avRegex = Regex("""^\s*[aA][vV](\d+)\s*$""")

    /**
     * 解析用户输入为 BV 号。
     *
     * 支持纯 BV 号、纯 AV 号与 B 站视频链接（含 `bilibili://video/` 协议链接）。
     * 输入不是视频 ID 时返回 null，调用方应回退到普通搜索。
     *
     * @param input 用户输入的搜索关键词。
     * @return 规范化后的 BV 号（BV 号保留原文大小写，AV 号与链接会转换），无法识别时返回 null。
     */
    fun parseBvid(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null

        // 链接优先：避免链接里的其它部分干扰纯 ID 匹配
        linkBvidRegex.find(text)?.let { return normalizeBvid(it.groupValues[1]) }
        linkAvRegex.find(text)?.let { return avToBvidOrNull(it.groupValues[1]) }

        bvidRegex.matchEntire(text)?.let { return normalizeBvid(it.groupValues[1]) }
        avRegex.matchEntire(text)?.let { return avToBvidOrNull(it.groupValues[1]) }

        return null
    }

    /**
     * 判断输入是否为视频 ID。
     *
     * @param input 用户输入的搜索关键词。
     */
    fun isVideoId(input: String): Boolean = parseBvid(input) != null

    /**
     * 规范化 BV 号。
     *
     * 第 3 位固定为大写 `V`（部分用户会输入小写 `bv`）；其余位保持原样，
     * 因为 BV 号大小写敏感。字符集校验不通过时返回 null，避免把
     * `BV1xx411c0mD`（含易混字符 0）这类手误当作有效 ID。
     *
     * @param raw 原始 BV 号字符串。
     */
    private fun normalizeBvid(raw: String): String? {
        if (raw.length != BVID_LENGTH) return null
        val bvid = "BV" + raw.substring(2)
        // 跳过前缀校验，逐字符确认正文都在合法字符集内
        if (bvid.substring(2).any { it !in BVID_ALPHABET }) return null
        return bvid
    }

    /**
     * AV 号转 BV 号。
     *
     * 超出 AV 号取值范围（大于 0、小于 2^51）时返回 null，
     * 避免超大数字触发 [AvBvConverter] 里的非法运算。
     *
     * @param digit AV 号数字部分。
     */
    private fun avToBvidOrNull(digit: String): String? {
        val aid = digit.toLongOrNull() ?: return null
        if (aid <= 0L || aid >= (1L shl 51)) return null
        return AvBvConverter.av2bv(aid)
    }
}
