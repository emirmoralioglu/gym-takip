package com.emir.gym.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiModelFixTest {
    @Test fun defaultIsNewModel() {
        assertEquals("gemini-3.5-flash-lite", GeminiWire.DEFAULT_MODEL)
        assertTrue(GeminiWire.DEFAULT_MODEL in GeminiWire.SUGGESTED_MODELS)
    }

    @Test fun retiredModelsMoveToDefault() {
        for (m in listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash", "gemini-2.0-flash-lite")) {
            assertEquals(m, GeminiWire.DEFAULT_MODEL, ConfigRules.migrateModel(ProviderId.GEMINI, m))
        }
    }

    @Test fun otherModelsUntouched() {
        assertEquals("gemini-3.5-flash-lite", ConfigRules.migrateModel(ProviderId.GEMINI, "gemini-3.5-flash-lite"))
        assertEquals("gemini-3.8-flash", ConfigRules.migrateModel(ProviderId.GEMINI, "gemini-3.8-flash"))
        assertEquals("benim-ozel-model", ConfigRules.migrateModel(ProviderId.GEMINI, "benim-ozel-model"))
        assertEquals("gemini-2.5-flash", ConfigRules.migrateModel(ProviderId.OPENAI_COMPAT, "gemini-2.5-flash"))
    }

    @Test fun geminiModelErrorsAreGuiding() {
        val body = """{"error":{"message":"models/x is not found, secret-KEY-123"}}"""
        for ((code, b) in listOf(404 to null, 404 to body, 403 to body, 400 to body)) {
            val e = ErrorMapper.fromHttp(code, null, b, ProviderId.GEMINI)
            assertEquals(AssistantError.Kind.MODEL_NOT_FOUND, e.kind)
            assertTrue(e.message.contains("Bu model bulunamadı ya da artık kullanılamıyor"))
            assertTrue(e.message.contains("gemini-3.5-flash-lite"))
            assertFalse(e.message.contains("secret-KEY"))
        }
    }

    @Test fun otherProvidersAndCasesUnchanged() {
        assertEquals("Model bulunamadı. Ayarlardaki model adını kontrol et.", ErrorMapper.fromHttp(404, null, "model", ProviderId.ANTHROPIC).message)
        assertEquals(AssistantError.Kind.UNAUTHORIZED, ErrorMapper.fromHttp(403, null, "model", ProviderId.OPENAI_COMPAT).kind)
        assertEquals(AssistantError.Kind.UNAUTHORIZED, ErrorMapper.fromHttp(403, null, "API key invalid", ProviderId.GEMINI).kind)
        assertEquals(AssistantError.Kind.BAD_REQUEST, ErrorMapper.fromHttp(400, null, "bad", ProviderId.GEMINI).kind)
    }
}
