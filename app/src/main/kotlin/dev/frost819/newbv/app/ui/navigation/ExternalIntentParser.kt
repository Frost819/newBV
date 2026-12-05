package dev.frost819.newbv.app.ui.navigation

import android.content.Intent
import java.net.URI
import java.net.URLDecoder

/**
 * 待处理的外部导航请求包装类。
 *
 * 通过递增的 [token] 保证即使连续两次投屏同一视频，Compose 的 `LaunchedEffect` 也会触发重新导航。
 *
 * @property route 目标 Navigation-Compose 路由对象
 * @property token 单调递增的请求序号
 */
data class PendingExternalRoute(
    val route: Any,
    val token: Long,
)

private val bvidRegex = Regex("""(?i)\b(BV[0-9A-Za-z]{10})\b""")
private val avidPathRegex = Regex("""(?i)/video/av(\d+)""")
private val epPathRegex = Regex("""(?i)/bangumi/play/ep(\d+)""")
private val ssPathRegex = Regex("""(?i)/bangumi/play/ss(\d+)""")
private val numericPathRegex = Regex("""^/?(\d+)$""")

/**
 * 解析外部传入的 [Intent]（Intent Extras 或 `ACTION_VIEW` DeepLink URI），
 * 转换为应用内对应的类型安全路由对象。
 *
 * 支持的入口形式：
 * 1. Intent Extras（与旧版 BV 兼容）：`avid`/`aid`、`cid`、`bvid`、`epid`、`seasonId`/`sid`、`roomId`/`room_id`、`title`、`detail`
 * 2. 自定义 Scheme：`newbv://video?...`、`newbv://bangumi?...`、`newbv://live?...`、`bilibili://video/...`
 * 3. B 站网页链接：`https://www.bilibili.com/video/BV...`、`av...`、`/bangumi/play/ep...`、`ss...`、`https://live.bilibili.com/...`
 *
 * @param intent 外部启动或 `onNewIntent` 收到的 [Intent]
 * @return 解析得到的路由对象（[VideoPlayerRoute]、[VideoDetailRoute]、[PgcFeatureRoute] 或 [LivePlayerRoute]），无匹配时返回 `null`
 */
fun parseExternalIntent(intent: Intent?): Any? {
    if (intent == null) return null

    // 1. 优先解析显式 Intent Extras（如 tv-daemon / adb am start 传入）
    val fromExtras =
        parseExternalParams(
            aid = intent.getLongOrStringExtra("avid") ?: intent.getLongOrStringExtra("aid"),
            cid = intent.getLongOrStringExtra("cid"),
            bvid = intent.getStringExtra("bvid"),
            epid = intent.getLongOrStringExtra("epid") ?: intent.getLongOrStringExtra("epId"),
            seasonId = intent.getLongOrStringExtra("seasonId") ?: intent.getLongOrStringExtra("sid"),
            roomId = intent.getLongOrStringExtra("roomId") ?: intent.getLongOrStringExtra("room_id"),
            title = intent.getStringExtra("title"),
            openDetail = intent.getBooleanExtra("detail", false),
        )
    if (fromExtras != null) return fromExtras

    // 2. 回退解析 ACTION_VIEW 的 URI（newbv:// / bilibili:// / https://...bilibili.com/...）
    val dataString = intent.dataString?.trim().orEmpty()
    if (dataString.isNotEmpty()) {
        return parseExternalUri(dataString)
    }
    return null
}

/**
 * 将外部参数解析为对应的应用内导航路由。
 *
 * @param aid 视频 AV 号
 * @param cid 分 P 视频 CID（可选，未传时为 0，由播放页自动拉取）
 * @param bvid 视频 BV 号（可选）
 * @param epid 番剧单集 EP ID（可选）
 * @param seasonId 番剧 Season ID（可选）
 * @param roomId 直播间号（可选）
 * @param title 视频/直播标题（可选）
 * @param openDetail 为 `true` 时跳转到详情页而非直接播放
 * @return 对应路由对象，参数全部无效时返回 `null`
 */
@Suppress("LongParameterList")
fun parseExternalParams(
    aid: Long? = null,
    cid: Long? = null,
    bvid: String? = null,
    epid: Long? = null,
    seasonId: Long? = null,
    roomId: Long? = null,
    title: String? = null,
    openDetail: Boolean = false,
): Any? {
    val cleanTitle = title?.trim().orEmpty()
    val validRoomId = roomId?.takeIf { it > 0L }
    if (validRoomId != null) {
        return LivePlayerRoute(roomId = validRoomId, title = cleanTitle)
    }

    val validAid = aid?.takeIf { it > 0L } ?: 0L
    val validCid = cid?.takeIf { it > 0L } ?: 0L
    val validBvid = bvid?.trim()?.let { bvidRegex.find(it)?.groupValues?.get(1) }.orEmpty()
    val validEpid = epid?.takeIf { it > 0L }
    val validSeasonId = seasonId?.takeIf { it > 0L } ?: 0L

    return when {
        validAid > 0L || validBvid.isNotEmpty() -> {
            if (openDetail) {
                VideoDetailRoute(aid = validAid, bvid = validBvid, epid = validEpid)
            } else {
                VideoPlayerRoute(
                    aid = validAid,
                    cid = validCid,
                    bvid = validBvid,
                    epid = validEpid,
                    title = cleanTitle,
                )
            }
        }
        validEpid != null || validSeasonId > 0L -> {
            PgcFeatureRoute(seasonId = validSeasonId, epid = validEpid)
        }
        else -> null
    }
}

/**
 * 解析外部 DeepLink / B 站网页 URL 字符串为对应的应用内路由。
 *
 * 纯 JVM 实现，不依赖 Android 框架类，便于单元测试覆盖。
 *
 * @param uriString 原始 URI 字符串
 * @return 对应路由对象，无法识别时返回 `null`
 */
fun parseExternalUri(uriString: String): Any? {
    val trimmed = uriString.trim()
    if (trimmed.isEmpty()) return null

    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase().orEmpty()
    val host = uri.host?.lowercase().orEmpty()
    val path = uri.path.orEmpty()
    val query = parseQueryParams(uri.rawQuery)
    val openDetail = query["detail"] == "1" || query["detail"].equals("true", ignoreCase = true)
    val title = query["title"].orEmpty()

    return when (scheme) {
        "newbv" -> parseNewBvUri(host, path, query, title, openDetail)
        "bilibili" -> parseBilibiliSchemeUri(host, path, query, title, openDetail)
        "http", "https" -> parseBilibiliWebUri(host, path, query, title, openDetail)
        else -> null
    }
}

private fun parseNewBvUri(
    host: String,
    path: String,
    query: Map<String, String>,
    title: String,
    openDetail: Boolean,
): Any? {
    val aid = query["aid"]?.toLongOrNull() ?: query["avid"]?.toLongOrNull()
    val cid = query["cid"]?.toLongOrNull()
    val bvid = query["bvid"] ?: bvidRegex.find(path)?.groupValues?.get(1)
    val epid = query["epid"]?.toLongOrNull() ?: query["epId"]?.toLongOrNull()
    val seasonId = query["seasonId"]?.toLongOrNull() ?: query["sid"]?.toLongOrNull()
    val roomId =
        query["roomId"]?.toLongOrNull() ?: query["room_id"]?.toLongOrNull()
            ?: if (host == "live") {
                numericPathRegex
                    .find(path)
                    ?.groupValues
                    ?.get(1)
                    ?.toLongOrNull()
            } else {
                null
            }

    return when (host) {
        "live" -> parseExternalParams(roomId = roomId, title = title)
        "bangumi", "pgc", "season" ->
            parseExternalParams(
                aid = aid,
                cid = cid,
                bvid = bvid,
                epid = epid,
                seasonId = seasonId,
                title = title,
                openDetail = openDetail,
            )
        "video", "play", "detail", "" ->
            parseExternalParams(
                aid =
                    aid ?: numericPathRegex
                        .find(path)
                        ?.groupValues
                        ?.get(1)
                        ?.toLongOrNull(),
                cid = cid,
                bvid = bvid,
                epid = epid,
                seasonId = seasonId,
                roomId = roomId,
                title = title,
                openDetail = openDetail || host == "detail",
            )
        else -> null
    }
}

private fun parseBilibiliSchemeUri(
    host: String,
    path: String,
    query: Map<String, String>,
    title: String,
    openDetail: Boolean,
): Any? =
    when (host) {
        "video" -> {
            val seg = path.trim('/')
            val bvid = bvidRegex.find(seg)?.groupValues?.get(1)
            val aid = seg.removePrefix("av").removePrefix("AV").toLongOrNull()
            parseExternalParams(
                aid = aid,
                cid = query["cid"]?.toLongOrNull(),
                bvid = bvid,
                title = title,
                openDetail = openDetail,
            )
        }
        "bangumi" -> {
            val segs = path.trim('/').split('/')
            val seasonId = if (segs.size >= 2 && segs[0] == "season") segs[1].toLongOrNull() else null
            val epId = query["ep_id"]?.toLongOrNull() ?: query["epid"]?.toLongOrNull()
            parseExternalParams(epid = epId, seasonId = seasonId, title = title, openDetail = openDetail)
        }
        "live" -> {
            val roomId =
                numericPathRegex
                    .find(path)
                    ?.groupValues
                    ?.get(1)
                    ?.toLongOrNull()
            parseExternalParams(roomId = roomId, title = title)
        }
        else -> null
    }

private fun parseBilibiliWebUri(
    host: String,
    path: String,
    query: Map<String, String>,
    title: String,
    openDetail: Boolean,
): Any? {
    if (host == "live.bilibili.com") {
        val roomId =
            numericPathRegex
                .find(path)
                ?.groupValues
                ?.get(1)
                ?.toLongOrNull()
        return parseExternalParams(roomId = roomId, title = title)
    }
    if (host != "bilibili.com" && !host.endsWith(".bilibili.com")) return null

    epPathRegex.find(path)?.groupValues?.get(1)?.toLongOrNull()?.let { ep ->
        return parseExternalParams(epid = ep, title = title, openDetail = openDetail)
    }
    ssPathRegex.find(path)?.groupValues?.get(1)?.toLongOrNull()?.let { ss ->
        return parseExternalParams(seasonId = ss, title = title, openDetail = openDetail)
    }
    val bvid = bvidRegex.find(path)?.groupValues?.get(1)
    val aid =
        avidPathRegex
            .find(path)
            ?.groupValues
            ?.get(1)
            ?.toLongOrNull()
    val cid = query["cid"]?.toLongOrNull()
    return parseExternalParams(
        aid = aid,
        cid = cid,
        bvid = bvid,
        title = title,
        openDetail = openDetail,
    )
}

private fun parseQueryParams(rawQuery: String?): Map<String, String> {
    if (rawQuery.isNullOrBlank()) return emptyMap()
    val result = LinkedHashMap<String, String>()
    for (pair in rawQuery.split('&')) {
        if (pair.isEmpty()) continue
        val idx = pair.indexOf('=')
        val key = decodeQueryComponent(if (idx >= 0) pair.substring(0, idx) else pair)
        val value = if (idx >= 0) decodeQueryComponent(pair.substring(idx + 1)) else ""
        if (key.isNotEmpty()) {
            result[key] = value
        }
    }
    return result
}

private fun decodeQueryComponent(raw: String): String =
    runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)

private fun Intent.getLongOrStringExtra(key: String): Long? {
    if (!hasExtra(key)) return null
    val extras = extras ?: return null
    @Suppress("DEPRECATION")
    return when (val raw = extras.get(key)) {
        is Long -> raw
        is Int -> raw.toLong()
        is String -> raw.trim().toLongOrNull()
        else -> null
    }
}
