package dev.frost819.newbv.app.util

import java.net.URI

/** 只接受闭区间 `Range`（`bytes=a-b`）的 CDN 域名后缀。 */
private val CLOSED_RANGE_ONLY_HOST_SUFFIXES = listOf(".akamaized.net")

/**
 * 把只接受闭区间 `Range` 的 CDN 候选取到末尾，其余候选保持原有顺序。
 *
 * 海外下发的 `upos-hz-mirrorakam.akamaized.net` 对开区间 `Range: bytes=a-` 和不带 `Range`
 * 的请求一律返回 403，而播放器走渐进式数据源，只会发开区间请求；接口又常把它排在视频或音频
 * 候选的首位，导致海外起播直接 403。测速发现不了这个问题：测速自己发的是闭区间请求。
 *
 * @return 重排后的候选；没有命中、只有一个候选或全部命中时顺序不变。
 */
internal fun List<String>.closedRangeOnlyHostsLast(): List<String> {
    val (otherHosts, closedRangeOnlyHosts) = partition { !isClosedRangeOnlyHost(it) }
    return if (closedRangeOnlyHosts.isEmpty()) this else otherHosts + closedRangeOnlyHosts
}

/** 这个地址的主机是否只接受闭区间 `Range`；URL 解析失败按不受限处理。 */
private fun isClosedRangeOnlyHost(url: String): Boolean {
    val host = runCatching { URI(url).host }.getOrNull().orEmpty()
    return CLOSED_RANGE_ONLY_HOST_SUFFIXES.any { host.endsWith(it, ignoreCase = true) }
}
