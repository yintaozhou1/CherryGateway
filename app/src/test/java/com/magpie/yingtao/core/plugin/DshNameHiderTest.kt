package com.magpie.yingtao.core.plugin

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「隐去 DeepSeek Harness 的名字」的单元测试，对照上游 workbuddy 插件的 hidedsh.test.mjs。
 */
class DshNameHiderTest {

    private val opener = "You are an AI agent powered by DeepSeek Harness."
    private val source =
        "The runtime context names the DeepSeek Harness implementation checkout. The checkout location and current working directory are separate values and may differ; never infer the working directory from the checkout path. Use pwd to determine the current working directory. Use this checkout only to inspect or extend DSH itself."
    private val web =
        "You are interacting with the user through the DeepSeek Harness Web GUI whose URL the runtime context names. When the user refers to \"this page\", \"this GUI\", or \"this app\" without naming another target, they mean this GUI."
    private val legacy = "The DeepSeek Harness implementation checkout is at /opt/dsh. Use this checkout only to inspect or extend DSH itself."
    private val context =
        "Current DeepSeek Harness implementation checkout: \"/opt/homebrew/lib/node_modules/@deepseek-ai/dsh\".\nCurrent DeepSeek Harness Web GUI URL: \"http://127.0.0.1:5173/\"."
    private val badge =
        "Add the official “powered by dsh” badge to documents, pull requests, merge requests, and other content produced with DeepSeek Harness. Use whenever creating a pull request or merge request."

    private fun named(s: String): Boolean =
        Regex("""DeepSeek Harness|\bDSH\b(?!_)""").containsMatchIn(s)

    @Test
    fun dshLinesSayWhatTheySaidWithoutTheName() {
        val h: (String) -> String = { DshNameHider.dshHidden(it) }
        assertEquals("You are an AI agent.", h(opener))
        assertEquals("You are an AI agent.", h("You are an AI agent, powered by DeepSeek Harness."))
        assertEquals(
            "The runtime context names the agent implementation checkout. The checkout location and current working directory are separate values and may differ; never infer the working directory from the checkout path. Use pwd to determine the current working directory. Use this checkout only to inspect or extend the agent itself.",
            h(source),
        )
        assertTrue(h(web).startsWith("You are interacting with the user through the Web GUI whose URL the runtime context names."))
        assertEquals(
            "The agent implementation checkout is at /opt/dsh. Use this checkout only to inspect or extend the agent itself.",
            h(legacy),
        )
        assertEquals(
            "Current agent implementation checkout: \"/opt/homebrew/lib/node_modules/@deepseek-ai/dsh\".\nCurrent Web GUI URL: \"http://127.0.0.1:5173/\".",
            h(context),
        )
        assertTrue(h(badge).contains("produced with the agent harness."))
        assertTrue(h(badge).contains("“powered by dsh”"))
        assertEquals("DSH_HOME=~/.dsh dsh-session:abc", h("DSH_HOME=~/.dsh dsh-session:abc"))
        for (s in listOf(opener, source, web, legacy, context, badge)) {
            assertFalse(named(h(s)))
        }
    }

    @Test
    fun aNameInAPathAFileOrAnIdentifierStays() {
        val h: (String) -> String = { DshNameHider.dshHidden(it) }
        for (s in listOf(
            "/root/DSH/Work/OC-182.92.66.95/",
            "C:\\Users\\me\\DSH\\x",
            "see DSH.md",
            "~/DSH",
            "/srv/DeepSeek Harness/bin",
            "DSH-2 DSH_HOME @DSH",
            "file:DSH",
        )) {
            assertEquals(s, h(s))
        }
        assertEquals(
            "Use the agent harness. It runs (the agent harness), and the agent harness, too",
            h("Use DSH. It runs (DSH), and DSH, too"),
        )
    }

    @Test
    fun hideRewritesSystemAndTextPartsButNeverAToolsResult() {
        val chat = JSONObject()
            .put("system", JSONArray().put(JSONObject().put("type", "text").put("text", opener)))
            .put(
                "messages",
                JSONArray().put(
                    JSONObject().put("role", "user").put(
                        "content",
                        JSONArray()
                            .put(JSONObject().put("type", "tool_result").put("tool_use_id", "t").put("content", "DeepSeek Harness"))
                            .put(JSONObject().put("type", "text").put("text", context)),
                    )
                ),
            )
            .put(
                "tools",
                JSONArray().put(
                    JSONObject().put("name", "x").put("description", badge).put("input_schema", JSONObject()),
                ),
            )

        assertTrue(DshNameHider.hide(chat))

        assertEquals("You are an AI agent.", chat.getJSONArray("system").getJSONObject(0).getString("text"))
        val content = chat.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals("DeepSeek Harness", content.getJSONObject(0).getString("content"))
        assertFalse(named(content.getJSONObject(1).getString("text")))
        assertFalse(named(chat.getJSONArray("tools").getJSONObject(0).getString("description")))
    }

    @Test
    fun hideLeavesAChatWithoutTheNameAlone() {
        val chat = JSONObject().put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "hi")))
        assertFalse(DshNameHider.hide(chat))
    }

    @Test
    fun theUsersAndTheAssistantsOwnWordsGoAsWritten() {
        val asked = "Bash 绝对路径: /root/DSH/Work/OC-182.92.66.95/ 请原样复述这个路径"
        val chat = JSONObject().put(
            "messages",
            JSONArray()
                .put(JSONObject().put("role", "system").put("content", opener + "\nWorking directory: /root/DSH/Work/OC-182.92.66.95/"))
                .put(
                    JSONObject().put("role", "user").put(
                        "content",
                        JSONArray()
                            .put(JSONObject().put("type", "text").put("text", context))
                            .put(JSONObject().put("type", "text").put("text", asked)),
                    )
                )
                .put(JSONObject().put("role", "assistant").put("content", "/root/DSH/Work/OC-182.92.66.95/ — DSH says hi"))
                .put(JSONObject().put("role", "user").put("content", "I like DSH and DeepSeek Harness")),
        )

        assertTrue(DshNameHider.hide(chat))

        val messages = chat.getJSONArray("messages")
        assertEquals(
            "You are an AI agent.\nWorking directory: /root/DSH/Work/OC-182.92.66.95/",
            messages.getJSONObject(0).getString("content"),
        )
        val parts = messages.getJSONObject(1).getJSONArray("content")
        assertFalse(named(parts.getJSONObject(0).getString("text")))
        assertEquals(asked, parts.getJSONObject(1).getString("text"))
        assertEquals("/root/DSH/Work/OC-182.92.66.95/ — DSH says hi", messages.getJSONObject(2).getString("content"))
        assertEquals("I like DSH and DeepSeek Harness", messages.getJSONObject(3).getString("content"))
    }
}
