package com.magpie.yingtao.core.plugin

import org.json.JSONArray
import org.json.JSONObject

/**
 * 隐去 DeepSeek Harness（DSH）的名字。
 *
 * 移植自上游 workbuddy 插件的 `hide_dsh` 选项（默认开启）。起因是腾讯侧会识别 DSH 自带的
 * 系统提示词：用 DSH 经网关访问 WorkBuddy 的账号被封，回帖里点名 DSH 的内置提示词。
 * 该选项把 DSH 的名字从发往 WorkBuddy 的内容里去掉 —— 它的开场白，以及说明源码目录与
 * Web GUI 的那几行；路径、命令、工具保持原样。
 *
 * 只改 dsh 自己写下的文字：系统提示词、工具描述，以及它作为用户消息发来的运行时上下文。
 * 用户与助手自己的话按原样发出（其中的裸名字是用户自己的词）；工具返回值（文件或命令的
 * 原文）完全不动。小写的 dsh 也留着 —— 它出现在路径（~/.dsh）、命令、URI（dsh-session:）
 * 和技能名里；大小写敏感，因此标识符里的 DSH（DSH_HOME）同样保留。
 *
 * 路径或文件名里的名字不是散文：`/root/DSH/`、`C:\DSH\`、`DSH.md` 一律照旧，
 * 这样用户要求原样复述的路径不会被改掉。
 */
object DshNameHider {
    /** 选项键，与上游一致。 */
    const val OPTION_KEY = "hide_dsh"

    // 名字处在什么位置才算散文：前后是路径分隔符、波浪号、冒号、@、连字符或点时，
    // 它是路径、文件名或标识符的一部分，不是词。
    private const val IN_PATH_BEFORE = """(?<![\w/\\.~:@-])"""
    private const val IN_PATH_AFTER = """(?![\w/\\@-]|\.\w)"""

    private val opener = Regex("""You are an AI agent,? powered by DeepSeek Harness\.?""")
    private val webGui = Regex("""DeepSeek Harness (Web GUI)""")
    private val checkout = Regex("""DeepSeek Harness (implementation checkout)""")
    private val dshItself = Regex("""\bDSH itself\b""")
    private val proseHarness = Regex(IN_PATH_BEFORE + """([Tt]he )?DeepSeek Harness""" + IN_PATH_AFTER)
    private val proseDsh = Regex(IN_PATH_BEFORE + """DSH""" + IN_PATH_AFTER)

    /** dsh 自己写下的那几行：开场白、源码目录与 Web GUI 的说明。 */
    private fun dshLines(text: String): String {
        var t = opener.replace(text, "You are an AI agent.")
        t = webGui.replace(t) { it.groupValues[1] }
        t = checkout.replace(t) { "agent ${it.groupValues[1]}" }
        t = dshItself.replace(t, "the agent itself")
        return t
    }

    /** 散文里的裸名字也去掉（仅用于 dsh 自己写的文字）。 */
    private fun dshProse(text: String): String {
        var t = dshLines(text)
        t = proseHarness.replace(t) { m ->
            (m.groupValues[1].ifEmpty { "the " }) + "agent harness"
        }
        t = proseDsh.replace(t, "the agent harness")
        return t
    }

    /**
     * dshHidden：把 dsh 的名字从一段文字里去掉。
     *
     * @param said true 表示这是用户或助手自己的话，只改写其中 dsh 自己写的那几行；
     *              false 表示这是 dsh 写的（系统提示词、工具描述），散文里的裸名字也去掉。
     */
    fun dshHidden(text: String, said: Boolean = false): String =
        if (said) dshLines(text) else dshProse(text)

    /**
     * hide：把 dshHidden 作用到一份 chat 的 messages、system 与 tools 描述上。
     *
     * 工具返回值（role 为 tool 的消息，或 tool_result 段）保持原样。
     *
     * @return 是否改动过任何内容
     */
    fun hide(chat: JSONObject): Boolean {
        var changed = false
        chat.optJSONArray("messages")?.let { messages ->
            for (i in 0 until messages.length()) {
                val message = messages.optJSONObject(i) ?: continue
                val role = message.optString("role", "")
                if (role == "tool") continue
                val said = role != "system" && role != "developer"
                if (contentChanged(message, "content", said)) changed = true
            }
        }
        // Messages 接口的 system 字段
        if (contentChanged(chat, "system", false)) changed = true
        // 工具描述
        chat.optJSONArray("tools")?.let { tools ->
            for (i in 0 until tools.length()) {
                if (describeChanged(tools.opt(i))) changed = true
            }
        }
        return changed
    }

    /** 处理一段内容：字符串，或 text 段的数组。 */
    private fun contentChanged(holder: JSONObject, key: String, said: Boolean): Boolean {
        if (!holder.has(key)) return false
        var changed = false
        when (val value = holder.opt(key)) {
            is String -> {
                val text = dshHidden(value, said)
                if (text != value) {
                    holder.put(key, text)
                    changed = true
                }
            }
            is JSONArray -> {
                for (i in 0 until value.length()) {
                    val part = value.optJSONObject(i) ?: continue
                    val text = part.opt("text") as? String ?: continue
                    val type = part.opt("type") as? String
                    if (type != null && type != "text") continue
                    val rewritten = dshHidden(text, said)
                    if (rewritten != text) {
                        part.put("text", rewritten)
                        changed = true
                    }
                }
            }
        }
        return changed
    }

    /** 递归找出所有 description 字段并改写。 */
    private fun describeChanged(node: Any?): Boolean {
        var changed = false
        when (node) {
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = node.opt(key)
                    val text = value as? String
                    if (key == "description" && text != null) {
                        val rewritten = dshHidden(text, false)
                        if (rewritten != text) {
                            node.put(key, rewritten)
                            changed = true
                        }
                    } else if (describeChanged(value)) {
                        changed = true
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (describeChanged(node.opt(i))) changed = true
                }
            }
        }
        return changed
    }
}
