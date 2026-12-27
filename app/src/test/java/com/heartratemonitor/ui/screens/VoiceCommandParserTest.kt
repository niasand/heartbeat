package com.heartratemonitor.ui.screens

import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandParserTest {

    private val gson = Gson()

    @Test
    fun parseAlarm_parsesExampleWithoutApiKey() = runBlocking {
        val result = VoiceCommandParser.parseAlarm(
            apiKey = "",
            text = "帮我订一个3:30的闹钟 我要去赶飞机"
        )

        assertNotNull(result)
        assertEquals("赶飞机", result!!.eventName)
        assertEquals(3, result.hour)
        assertEquals(30, result.minute)
        assertEquals(0, result.dateOffsetDays)
    }

    @Test
    fun parseAlarm_parsesTomorrowAfternoonHalfHour() = runBlocking {
        val result = VoiceCommandParser.parseAlarm(
            apiKey = "",
            text = "明天下午3点半提醒我开会"
        )

        assertNotNull(result)
        assertEquals("开会", result!!.eventName)
        assertEquals(15, result.hour)
        assertEquals(30, result.minute)
        assertEquals(1, result.dateOffsetDays)
    }

    @Test
    fun buildChatRequestJson_usesDeepSeekOpenAiCompatiblePayload() {
        val json = VoiceCommandParser.buildChatRequestJson(
            systemPrompt = "只返回 JSON",
            userText = "煎牛排 7分钟",
            maxTokens = 100
        )
        val payload = gson.fromJson(json, VoiceCommandParser.ChatRequest::class.java)

        assertEquals("https://api.deepseek.com/chat/completions", VoiceCommandParser.API_BASE)
        assertEquals("deepseek-flash", payload.model)
        assertEquals(0.1, payload.temperature, 0.0)
        assertEquals(100, payload.maxTokens)
        assertEquals("json_object", payload.responseFormat.type)
        assertEquals("disabled", payload.thinking.type)
        assertEquals(2, payload.messages.size)
        assertEquals("system", payload.messages[0].role)
        assertEquals("只返回 JSON", payload.messages[0].content)
        assertEquals("user", payload.messages[1].role)
        assertEquals("煎牛排 7分钟", payload.messages[1].content)
        assertTrue(json.contains("\"response_format\""))
        assertTrue(json.contains("\"max_tokens\""))
        assertFalse(json.contains("siliconflow"))
        assertFalse(json.contains("sk-"))
    }

    @Test
    fun parseAssistantContent_readsChoicesMessageContent() {
        val body = """
            {
              "choices": [
                {
                  "message": {
                    "role": "assistant",
                    "content": "{\"eventName\":\"煎牛排\",\"minutes\":7,\"seconds\":0}"
                  }
                }
              ]
            }
        """.trimIndent()

        val content = VoiceCommandParser.parseAssistantContent(body)
        val parsed = VoiceCommandParser.parseTimerContent(content!!)

        assertEquals("煎牛排", parsed!!.eventName)
        assertEquals(7, parsed.minutes)
        assertEquals(0, parsed.seconds)
    }

    @Test
    fun parseTimerContent_acceptsMarkdownFencedJson() {
        val content = """
            ```json
            {"eventName":"冥想","minutes":5,"seconds":0}
            ```
        """.trimIndent()

        val parsed = VoiceCommandParser.parseTimerContent(content)

        assertNotNull(parsed)
        assertEquals("冥想", parsed!!.eventName)
        assertEquals(5, parsed.minutes)
        assertEquals(0, parsed.seconds)
    }

    @Test
    fun parseAlarmContent_acceptsMarkdownFencedJson() {
        val content = """
            ```json
            {"eventName":"赶飞机","hour":15,"minute":30,"dateOffsetDays":1}
            ```
        """.trimIndent()

        val parsed = VoiceCommandParser.parseAlarmContent(content)

        assertNotNull(parsed)
        assertEquals("赶飞机", parsed!!.eventName)
        assertEquals(15, parsed.hour)
        assertEquals(30, parsed.minute)
        assertEquals(1, parsed.dateOffsetDays)
    }

    @Test
    fun parseAssistantContent_returnsNullForErrorsAndEmptyChoices() {
        assertNull(VoiceCommandParser.parseAssistantContent(null))
        assertNull(VoiceCommandParser.parseAssistantContent(""))
        assertNull(VoiceCommandParser.parseAssistantContent("{not-json"))
        assertNull(VoiceCommandParser.parseAssistantContent("""{"error":{"message":"invalid api key"}}"""))
        assertNull(VoiceCommandParser.parseAssistantContent("""{"choices":[]}"""))
        assertNull(VoiceCommandParser.parseAssistantContent("""{"choices":[{"message":{"role":"assistant","content":"   "}}]}"""))
    }

    @Test
    fun parseTimerContent_returnsNullForInvalidJson() {
        assertNull(VoiceCommandParser.parseTimerContent("not json"))
        assertNull(VoiceCommandParser.parseAlarmContent("""{"eventName":"开会"}"""))
    }
}
