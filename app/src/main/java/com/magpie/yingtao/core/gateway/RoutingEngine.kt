package com.magpie.yingtao.core.gateway

import com.magpie.yingtao.core.plugin.AccountInfo
import com.magpie.yingtao.core.plugin.UpstreamProvider
import com.magpie.yingtao.core.store.gatewaySettings
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 多账号路由引擎，按 magpie 源码语义移植（internal/routes/strategies.go、
 * internal/gateway/affinity.go、sink.go、restLast、routing.go）。
 *
 * 策略（配置值与 magpie JSON 一致）：
 * - ""（smart）      额度优先：Smart
 * - order            按顺序：Ordered
 * - drain            用完再换：Drain
 * - pace-drain       到期前逐个用完：PaceDrain
 * - rotate           轮流：Rotate
 * - usage            用量少的优先：LeastUsed
 * - pace             到期前用完：Pace
 * - weight           按权重：Weighted（平滑加权轮询）
 * - free             免费优先：FreeFirst
 * - fast             速度优先：Fastest
 *
 * 限流沉底（sink）：保持原位（sink=false）/ 排到最后（sink=true，默认）。
 * 会话保持（affinity）：""（自动）/ session / turn / off / strict。
 */
object RoutingEngine {

    data class AffinityEntry(
        val accountId: String,
        val at: Long,
        val cachedTokens: Long,
        val promptTokens: Long,
        val turn: Int,
    )

    private data class AccountStat(
        val tokens: Double = 0.0,
        val tokensAt: Long = 0L,
        val ttftMs: Double = 0.0,
        val tps: Double = 0.0,
        val calls: Int = 0,
    )

    private data class RestEntry(val until: Long, val level: Int, val reason: String)
    private data class SunkEntry(val at: Long, val seq: Long)

    private val stats = ConcurrentHashMap<String, AccountStat>()
    private val rests = ConcurrentHashMap<String, RestEntry>()
    private val sunk = ConcurrentHashMap<String, SunkEntry>()
    private val sinkSeq = java.util.concurrent.atomic.AtomicLong(0)
    private val usageCache = ConcurrentHashMap<String, Pair<Long, UsageSnapshot>>()
    private val affinity = ConcurrentHashMap<String, AffinityEntry>()
    private val drains = ConcurrentHashMap<String, Pair<String, Boolean>>() // key + past
    private val turns = ConcurrentHashMap<String, Int>()
    private val weightedCur = ConcurrentHashMap<String, ConcurrentHashMap<String, Double>>()
    private val probes = ConcurrentHashMap<String, Int>()

    data class UsageSnapshot(val usedPercent: Double?, val resetAt: Long?, val free: Boolean, val plan: String)

    data class Candidate(
        val accountId: String,
        val usedPercent: Double?,
        val resetAt: Long?,
        val free: Boolean,
        val tokens: Long,
        val ttftMs: Double,
        val tps: Double,
        val weight: Int,
        val resting: Boolean,
        val restUntilMs: Long,
        val learning: Boolean,
        val known: Boolean,
    )

    // ---------------------------------------------------------------- 策略值规范化

    /** 将旧版/别名值归一为 magpie 配置值。 */
    fun normalizeStrategy(raw: String): String = when (raw) {
        "smart", "auto", "" -> ""
        "ordered", "order" -> "order"
        "drain" -> "drain"
        "paceDrain", "pace-drain" -> "pace-drain"
        "rotate" -> "rotate"
        "leastUsed", "usage" -> "usage"
        "pace" -> "pace"
        "weighted", "weight" -> "weight"
        "freeFirst", "free" -> "free"
        "fastest", "fast" -> "fast"
        else -> ""
    }

    /** 将旧版/别名值归一为 magpie affinity 值。 */
    fun normalizeAffinity(raw: String): String = when (raw) {
        "auto", "" -> ""
        "session" -> "session"
        "turn" -> "turn"
        "off" -> "off"
        "strict" -> "strict"
        else -> ""
    }

    fun strategyLabel(value: String): String = when (normalizeStrategy(value)) {
        "" -> "额度优先"
        "order" -> "按顺序"
        "drain" -> "用完再换"
        "pace-drain" -> "到期前逐个用完"
        "rotate" -> "轮流"
        "usage" -> "用量少的优先"
        "pace" -> "到期前用完"
        "weight" -> "按权重"
        "free" -> "免费优先"
        "fast" -> "速度优先"
        else -> "额度优先"
    }

    fun affinityLabel(value: String): String = when (normalizeAffinity(value)) {
        "" -> "自动（当前选中）"
        "session" -> "整个会话"
        "turn" -> "一轮之内"
        "off" -> "关闭"
        "strict" -> "严格"
        else -> "自动（当前选中）"
    }

    // ---------------------------------------------------------------- 运行时状态

    fun accountKey(providerId: String, accountId: String): String = "$providerId|$accountId"

    /** 记一次失败：按 magpie Rest 分档设置冷却（429 基线 1 分钟倍增封顶 30 分钟，其他失败 1 分钟倍增封顶 10 分钟）。 */
    fun markFailure(providerId: String, accountId: String, status: Int, modelId: String = "") {
        val key = accountKey(providerId, accountId)
        val now = System.currentTimeMillis()
        val old = rests[key]
        val active = old != null && old.until > now && now - old.until < 30 * 60_000L
        val level = if (active) old!!.level else 0
        val rate = status == 429 || status == 403
        val base = 60_000L
        val cap = if (rate) 30 * 60_000L else 10 * 60_000L
        val ms = minOf(cap, base * (1L shl level.coerceAtMost(6)))
        rests[key] = RestEntry(now + ms, level + 1, if (rate) "failRate" else "failOther")
        // 限流且非模型已满时记沉底（sink）；与 Rest 正交，Rest 到期不清除
        if (rate) markSunk(key, modelId)
    }

    fun markRateLimited(providerId: String, accountId: String, cooldownMs: Long = 60_000L) {
        val key = accountKey(providerId, accountId)
        val now = System.currentTimeMillis()
        rests[key] = RestEntry(now + cooldownMs, 1, "failRate")
        markSunk(key, "")
    }

    fun markSuccess(providerId: String, accountId: String) {
        rests.remove(accountKey(providerId, accountId))
    }

    private fun markSunk(key: String, modelId: String) {
        val now = System.currentTimeMillis()
        val seq = sinkSeq.incrementAndGet()
        sunk[key] = SunkEntry(now, seq)
        if (modelId.isNotEmpty()) sunk["$key/$modelId"] = SunkEntry(now, sinkSeq.incrementAndGet())
    }

    fun clearSunk(providerId: String, accountId: String) {
        sunk.remove(accountKey(providerId, accountId))
    }

    fun clearAllRuntime() {
        rests.clear(); sunk.clear(); drains.clear()
        turns.clear(); weightedCur.clear(); probes.clear()
    }

    /** 记一次成功调用；token 计数按 1 小时半衰期衰减。 */
    fun recordOutcome(providerId: String, accountId: String, tokens: Long, firstTokenMs: Long, totalMs: Long) {
        val key = accountKey(providerId, accountId)
        val now = System.currentTimeMillis()
        val old = stats[key] ?: AccountStat()
        val decayed = if (old.tokensAt > 0) {
            val hours = (now - old.tokensAt) / 3600_000.0
            old.tokens * 2.0.pow(-hours)
        } else old.tokens
        val tps = if (totalMs > 0 && tokens > 0) tokens * 1000.0 / totalMs else old.tps
        val ttft = if (firstTokenMs > 0) firstTokenMs.toDouble() else old.ttftMs
        stats[key] = AccountStat(
            tokens = decayed + max(1L, tokens),
            tokensAt = now,
            ttftMs = if (old.calls == 0 || firstTokenMs <= 0) ttft else old.ttftMs * 0.8 + ttft * 0.2,
            tps = if (old.calls == 0 || tps <= 0.0) tps else old.tps * 0.8 + tps * 0.2,
            calls = old.calls + 1,
        )
    }

    private fun tokensOf(key: String): Long {
        val s = stats[key] ?: return 0L
        if (s.tokensAt == 0L) return 0L
        val hours = (System.currentTimeMillis() - s.tokensAt) / 3600_000.0
        return (s.tokens * 2.0.pow(-hours)).toLong()
    }

    fun cachedUsage(providerId: String, accountId: String): UsageSnapshot? {
        val hit = usageCache[accountKey(providerId, accountId)] ?: return null
        if (System.currentTimeMillis() - hit.first > 60_000L) return null
        return hit.second
    }

    fun putUsage(providerId: String, accountId: String, snapshot: UsageSnapshot) {
        usageCache[accountKey(providerId, accountId)] = System.currentTimeMillis() to snapshot
    }

    suspend fun refreshUsage(provider: UpstreamProvider, accountId: String) {
        val info = runCatching { provider.usage(accountId) }.getOrNull() ?: return
        val main = info.windows.filter { !it.aside }.maxByOrNull { it.usedPercent ?: -1.0 }
        putUsage(
            provider.id, accountId,
            UsageSnapshot(
                usedPercent = main?.usedPercent,
                resetAt = main?.resetAt,
                free = info.windows.any { it.free } || main?.free == true,
                plan = info.plan,
            ),
        )
    }

    // ---------------------------------------------------------------- 会话保持

    fun recordAffinity(scope: String, conversationKey: String, accountId: String, cachedTokens: Long, promptTokens: Long, turn: Int) {
        affinity["$scope|$conversationKey"] = AffinityEntry(
            accountId = accountId,
            at = System.currentTimeMillis(),
            cachedTokens = cachedTokens,
            promptTokens = promptTokens,
            turn = turn,
        )
    }

    fun clearAffinity(scope: String, conversationKey: String) {
        affinity.remove("$scope|$conversationKey")
    }

    /** 显式 session ID 优先级与 magpie sessionHeaders 一致，其次首条用户消息哈希。 */
    fun conversationKey(headers: Map<String, String>, messages: JSONArray?): String {
        val order = listOf(
            "x-opencode-session", "x-session-affinity", "x-session-id", "session_id",
            "session-id", "x-claude-code-session-id", "x-conversation-id",
            "x-deepseek-harness-session-id", "x-mavis-session-id", "x-grok-session-id",
            "x-magpie-claude-session", "x-magpie-session",
        )
        val headerId = order.firstNotNullOfOrNull { headers[it]?.trim()?.takeIf { v -> v.isNotEmpty() } }
        if (headerId != null) return "session:$headerId"
        val firstUser = messages?.let { arr ->
            (0 until arr.length()).asSequence().mapNotNull { arr.optJSONObject(it) }
                .firstOrNull { it.optString("role") == "user" }
        }
        val text = when (val c = firstUser?.opt("content")) {
            is String -> c
            is JSONArray -> (0 until c.length()).joinToString("") { i ->
                val p = c.optJSONObject(i)
                p?.optString("text") ?: c.optString(i)
            }
            else -> ""
        }.trim()
        return if (text.isEmpty()) "anon:${System.currentTimeMillis() / 60_000}" else
            "first:" + com.magpie.yingtao.core.util.Crypto.sha256Hex(text).take(24)
    }

    /** 用户轮数：以 user 消息数近似。 */
    fun turnCount(messages: JSONArray?): Int {
        if (messages == null) return 1
        var n = 0
        for (i in 0 until messages.length()) {
            if (messages.optJSONObject(i)?.optString("role") == "user") n++
        }
        return max(1, n)
    }

    // ---------------------------------------------------------------- 主排序

    suspend fun order(
        provider: UpstreamProvider,
        accounts: List<AccountInfo>,
        modelId: String,
        conversationKey: String,
        turn: Int,
        preferred: String? = null,
    ): List<String> {
        if (accounts.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        val scope = "${provider.id}/$modelId"
        val strategy = normalizeStrategy(gatewaySettings.routeStrategy)
        val candidates = accounts.map { acc ->
            val key = accountKey(provider.id, acc.accountId)
            val stat = stats[key]
            val usage = cachedUsage(provider.id, acc.accountId)
            val rest = rests[key]
            Candidate(
                accountId = acc.accountId,
                usedPercent = usage?.usedPercent,
                resetAt = usage?.resetAt,
                free = usage?.free == true,
                tokens = tokensOf(key),
                ttftMs = stat?.ttftMs ?: 0.0,
                tps = stat?.tps ?: 0.0,
                weight = weightOf(provider.id, acc.accountId),
                resting = rest != null && rest.until > now,
                restUntilMs = rest?.until ?: 0L,
                learning = usage == null,
                known = usage != null,
            )
        }
        val pool = "${provider.id}/$modelId"
        var ordered: List<Candidate> = when (strategy) {
            "order" -> candidates
            "drain" -> orderDrain(pool, candidates)
            "pace-drain" -> orderPaceDrain(pool, candidates)
            "rotate" -> orderRotate(pool, candidates)
            "usage" -> orderLeastUsed(candidates)
            "pace" -> orderPace(candidates)
            "weight" -> orderWeighted(pool, candidates)
            "free" -> orderFreeFirst(candidates)
            "fast" -> orderFastest(candidates)
            else -> orderSmart(candidates)
        }
        if (!preferred.isNullOrEmpty()) {
            ordered = ordered.sortedBy { if (it.accountId == preferred) 0 else 1 }
        }
        // 会话保持（affinity）：strict 过滤，其余置顶
        ordered = applyAffinity(ordered, scope, conversationKey, turn, strategy)
        // 沉底（sink）：排到最后，与 Rest 正交；rotate/weight 不做 Sink
        val sinkOn = gatewaySettings.rateLimitBehavior != "keep"
        if (sinkOn && strategy != "rotate" && strategy != "weight") {
            val sunkIds = accounts.filter { acc ->
                val k = accountKey(provider.id, acc.accountId)
                sunk.containsKey(k) || sunk.containsKey("$k/$modelId")
            }.map { it.accountId }.toSet()
            if (sunkIds.isNotEmpty()) {
                val kept = ordered.filter { it.accountId !in sunkIds }
                val sunkList = ordered.filter { it.accountId in sunkIds }
                    .sortedBy { sunk[accountKey(provider.id, it.accountId)]?.seq ?: Long.MAX_VALUE }
                ordered = kept + sunkList
            }
        }
        // restLast：休息中的排到最后（与 sunk 独立）
        val ready = ordered.filter { !it.resting }
        val resting = ordered.filter { it.resting }.sortedBy { it.restUntilMs }
        ordered = ready + resting
        return ordered.map { it.accountId }
    }

    private val lastTurn = ConcurrentHashMap<String, Int>()

    private fun applyAffinity(
        ordered: List<Candidate>,
        scope: String,
        conversationKey: String,
        turn: Int,
        strategy: String,
    ): List<Candidate> {
        val mode = normalizeAffinity(gatewaySettings.affinityMode)
        if (mode == "off") return ordered
        val key = "$scope|$conversationKey"
        val entry = affinity[key]
        val now = System.currentTimeMillis()
        // 30 天绑定保存期
        if (entry == null || now - entry.at > 30L * 24 * 3600_000L) return ordered
        val stickId = entry.accountId
        if (ordered.none { it.accountId == stickId }) return ordered
        val previousTurn = lastTurn[key] ?: entry.turn
        val withinTurn = turn <= previousTurn
        val sticky: Boolean = when (mode) {
            "strict" -> true
            "session" -> true
            "turn" -> withinTurn
            else -> { // auto：轮内始终粘住；跨轮需缓存值得保留且仍温热（5 分钟）
                if (withinTurn) true
                else if (strategy == "rotate") false
                else {
                    val worth = entry.cachedTokens + entry.promptTokens >= 1024
                    worth && now - entry.at < 5 * 60_000L
                }
            }
        }
        if (!sticky) return ordered
        if (mode == "strict") {
            // 严格模式：仅保留绑定账号；供应商内容拒绝等例外由调用方处理
            return ordered.filter { it.accountId == stickId }
        }
        return ordered.sortedBy { if (it.accountId == stickId) 0 else 1 }
    }

    fun noteTurn(scope: String, conversationKey: String, turn: Int) {
        lastTurn["$scope|$conversationKey"] = turn
    }

    // ---------------------------------------------------------------- 策略实现

    /** tier: <90% 有余量，[90%,98%) 低余量，>=98% 近用尽。 */
    private fun tier(used: Double?): Int = when {
        used == null -> 0
        used >= 98.0 -> 2
        used >= 90.0 -> 1
        else -> 0
    }

    private fun orderSmart(list: List<Candidate>): List<Candidate> {
        val fine = ArrayList<Candidate>()
        val low = ArrayList<Candidate>()
        val spent = ArrayList<Candidate>()
        for (c in list) when (tier(c.usedPercent)) {
            2 -> spent.add(c)
            1 -> low.add(c)
            else -> fine.add(c)
        }
        fine.sortWith(compareBy<Candidate>(
            { !it.learning }, // 未读数的先试一次
            { it.resetAt ?: Long.MAX_VALUE },
            { it.usedPercent ?: 0.0 },
        ))
        low.sortBy { it.usedPercent ?: 100.0 }
        spent.sortWith(compareBy<Candidate>({ it.usedPercent ?: 100.0 }, { it.tokens }))
        return fine + low + spent
    }

    private fun orderLeastUsed(list: List<Candidate>): List<Candidate> {
        fun place(c: Candidate): Int {
            val t = tier(c.usedPercent)
            return when {
                c.learning -> 0
                t == 0 && (c.known && ((c.usedPercent ?: 0.0) > 0.0 || c.resetAt != null)) -> 1
                t == 0 -> 2
                else -> t + 2
            }
        }
        return list.sortedWith(compareBy<Candidate>(
            { place(it) },
            { tier(it.usedPercent) },
            { it.usedPercent ?: 0.0 },
            { it.tokens },
        ))
    }

    private fun paceOf(c: Candidate): Double {
        val now = System.currentTimeMillis()
        val used = c.usedPercent ?: return 100.0 / 168.0 // 未知视作整周
        val left = (100.0 - used).coerceAtLeast(0.0)
        val reset = c.resetAt ?: 0L
        val hours = if (reset <= now) 168.0 else max(1.0, (reset - now) / 3600_000.0)
        return left / hours
    }

    private fun orderPace(list: List<Candidate>): List<Candidate> {
        val paced = list.sortedWith(compareBy<Candidate>(
            { tier(it.usedPercent) },
            { -paceOf(it) },
            { it.tokens },
        ))
        // 按带划分：低于带内最高 pace 90% 才开新带
        val result = ArrayList<Candidate>()
        var bandTop = Double.MAX_VALUE
        var band = ArrayList<Candidate>()
        fun flush() {
            band.sortBy { it.tokens }
            result.addAll(band)
            band = ArrayList()
        }
        for (c in paced) {
            if (tier(c.usedPercent) != 0 || c.learning) { flush(); result.add(c); continue }
            val p = paceOf(c)
            if (band.isEmpty() || p >= bandTop * 0.9) {
                if (band.isEmpty()) bandTop = p
                band.add(c)
            } else {
                flush()
                bandTop = p
                band.add(c)
            }
        }
        flush()
        val normal = result.filter { tier(it.usedPercent) == 0 }
        val low = result.filter { tier(it.usedPercent) == 1 }.sortedBy { it.usedPercent ?: 100.0 }
        val spent = result.filter { tier(it.usedPercent) == 2 }
            .sortedWith(compareBy<Candidate>({ it.usedPercent ?: 100.0 }, { it.tokens }))
        return normal + low + spent
    }

    private fun orderRotate(pool: String, list: List<Candidate>): List<Candidate> {
        val n = turns.merge(pool, 1) { a, _ -> if (a >= 1000000) 0 else a + 1 } ?: 1
        val start = (n - 1) % list.size
        return list.drop(start) + list.take(start)
    }

    private fun orderDrain(pool: String, list: List<Candidate>): List<Candidate> {
        val cur = drains[pool]
        val spent = { c: Candidate -> c.resting || (c.usedPercent ?: 0.0) >= 100.0 }
        var idx = list.indexOfFirst { it.accountId == cur?.first }
        if (idx < 0) {
            idx = list.indexOfFirst { !spent(it) }
            if (idx < 0) idx = 0
        } else if (cur?.second == true || spent(list[idx])) {
            var found = -1
            for (k in 1 until list.size) {
                val i = (idx + k) % list.size
                if (!spent(list[i])) { found = i; break }
            }
            if (found >= 0) idx = found
        }
        drains[pool] = list[idx].accountId to false
        return list.drop(idx) + list.take(idx)
    }

    private fun orderPaceDrain(pool: String, list: List<Candidate>): List<Candidate> {
        val paced = orderPace(list)
        val cur = drains[pool]
        val spent = { c: Candidate -> c.resting || (c.usedPercent ?: 0.0) >= 100.0 }
        val existing = list.firstOrNull { it.accountId == cur?.first }
        val pick: Candidate = if (existing != null && cur?.second != true && !spent(existing) && !existing.resting) {
            existing
        } else {
            paced.firstOrNull { !spent(it) && !it.learning && !it.resting }
                ?: paced.firstOrNull { !spent(it) && !it.resting }
                ?: paced.firstOrNull { !spent(it) }
                ?: paced.first()
        }
        drains[pool] = pick.accountId to false
        val out = ArrayList<Candidate>()
        // 可学习的醒着候选先试一次（不改游标）
        for (c in paced) {
            if (c.accountId != pick.accountId && c.learning && !spent(c) && !c.resting) out.add(c)
        }
        out.add(pick)
        for (c in paced) if (c.accountId != pick.accountId && out.none { it.accountId == c.accountId }) out.add(c)
        return out
    }

    /** 平滑加权轮询：cur 累加权重、选最大、选中者减总权重。 */
    private fun orderWeighted(pool: String, list: List<Candidate>): List<Candidate> {
        if (list.size == 1) return list
        val curMap = weightedCur.getOrPut(pool) { ConcurrentHashMap() }
        val ready = list.filter { !it.resting }
        if (ready.isEmpty()) return list
        val total = ready.sumOf { max(1, it.weight) }.toDouble()
        var best: Candidate? = null
        var bestVal = Double.NEGATIVE_INFINITY
        for (c in ready) {
            val next = (curMap[c.accountId] ?: 0.0) + max(1, c.weight)
            curMap[c.accountId] = next
            if (next > bestVal) { bestVal = next; best = c }
        }
        val chosen = best ?: ready.first()
        curMap[chosen.accountId] = (curMap[chosen.accountId] ?: 0.0) - total
        val ids = list.map { it.accountId }.toSet()
        curMap.keys.retainAll(ids)
        val idx = list.indexOfFirst { it.accountId == chosen.accountId }
        return list.drop(idx) + list.take(idx)
    }

    private fun orderFreeFirst(list: List<Candidate>): List<Candidate> {
        return list.sortedBy { if (it.free) 0 else 1 }
    }

    /** Fastest：估算耗时 = TTFT + 200×1000/TPS；1.1 倍分带；未测候选每 5 次探测一次。 */
    private fun orderFastest(list: List<Candidate>): List<Candidate> {
        val measuredTps = list.map { it.tps }.filter { it > 0.0 }.sorted()
        val medianTps = if (measuredTps.isEmpty()) 0.0 else measuredTps[measuredTps.size / 2]
        fun est(c: Candidate): Double {
            if (c.ttftMs <= 0.0 && c.tps <= 0.0) return Double.MAX_VALUE
            val tps = if (c.tps > 0.0) c.tps else medianTps
            return c.ttftMs + if (tps > 0.0) 200_000.0 / tps else 0.0
        }
        val ready = list.filter { !it.resting && tier(it.usedPercent) < 2 }
        val rest = list.filter { !it.resting && tier(it.usedPercent) >= 2 }
        val sleeping = list.filter { it.resting }
        val measured = ready.filter { it.ttftMs > 0.0 || it.tps > 0.0 }.sortedBy { est(it) }
        val unmeasured = ready.filter { it.ttftMs <= 0.0 && it.tps <= 0.0 }
        val ordered = ArrayList<Candidate>()
        val bands = ArrayList<ArrayList<Candidate>>()
        var bandTop = Double.MAX_VALUE
        for (c in measured) {
            val e = est(c)
            if (bands.isEmpty() || e > bandTop * 1.1) {
                bands.add(arrayListOf(c))
                bandTop = e
            } else bands.last().add(c)
        }
        if (unmeasured.isNotEmpty()) {
            val poolKey = list.joinToString(",") { it.accountId }
            val probeCount = probes.merge(poolKey, 1) { a, _ -> if (a >= 1000) 1 else a + 1 } ?: 1
            val probeIdx = (probeCount / 5) % unmeasured.size
            ordered.add(unmeasured[probeIdx])
            for (b in bands) ordered.addAll(b)
            unmeasured.forEachIndexed { i, c -> if (i != probeIdx) ordered.add(c) }
        } else {
            for (b in bands) ordered.addAll(b)
        }
        ordered.addAll(rest)
        ordered.addAll(sleeping.sortedBy { it.restUntilMs })
        return ordered
    }

    // ---------------------------------------------------------------- 权重

    private fun weightOf(providerId: String, accountId: String): Int {
        val raw = gatewaySettings.routeWeights()
        return raw.optInt("$providerId|$accountId", 1).coerceAtLeast(1)
    }

    fun setWeight(providerId: String, accountId: String, weight: Int) {
        val obj = gatewaySettings.routeWeights()
        obj.put("$providerId|$accountId", weight.coerceIn(1, 100))
        gatewaySettings.setRouteWeights(obj.toString())
    }

    fun statsText(providerId: String, accountId: String): String {
        val s = stats[accountKey(providerId, accountId)] ?: return ""
        return if (s.calls == 0) "" else "调用 ${s.calls} 次 · 首字 ${s.ttftMs.roundToInt()}ms · ${"%.1f".format(s.tps)} tok/s"
    }
}
