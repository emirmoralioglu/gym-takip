package com.emir.gym.assistant

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OneShotTest {
    private fun cfg(limit: Int? = null) = AssistantConfig(ProviderId.GEMINI, "m", "low", "", false, true, false, limit)
    private fun ok(text: String) = LlmResult(Status.COMPLETED, text = text)

    private fun run(provider: ScriptedProvider, usage: UsageStore = MemoryUsageStore(), key: String? = "k", cfg: AssistantConfig = cfg()) = runBlocking {
        OneShot.run(cfg, key, usage, { _, _ -> provider }, false, "sys", "veri")
    }

    @Test fun sendsOneToollessRequestAndCountsIt() {
        val p = ScriptedProvider(listOf(ok(" Güzel hafta ")))
        val usage = MemoryUsageStore()
        val r = run(p, usage)
        assertEquals(OneShotResult.Ok("Güzel hafta"), r)
        assertEquals(1, p.requests.size)
        assertTrue(p.requests[0].tools.isEmpty())
        assertEquals("sys", p.requests[0].system)
        assertEquals(1, usage.count(ProviderId.GEMINI))
    }

    @Test fun noKeyMakesNoRequest() {
        val p = ScriptedProvider(listOf(ok("x")))
        val r = run(p, key = null) as OneShotResult.Err
        assertEquals(AssistantError.Kind.NO_KEY, r.error.kind)
        assertEquals(0, p.requests.size)
    }

    @Test fun dailyLimitBlocksRequest() {
        val p = ScriptedProvider(listOf(ok("x")))
        val usage = MemoryUsageStore()
        val c = cfg(limit = 2) // etkin sinir floor(2*0.99)=1
        assertTrue(run(p, usage, cfg = c) is OneShotResult.Ok)
        val r = run(p, usage, cfg = c) as OneShotResult.Err
        assertEquals(AssistantError.Kind.DAILY_LIMIT, r.error.kind)
        assertEquals(1, p.requests.size)
    }

    @Test fun providerErrorIsMapped() {
        val p = ScriptedProvider(listOf(LlmResult(Status.ERROR, error = ErrorMapper.fromHttp(401))))
        val r = run(p) as OneShotResult.Err
        assertEquals(AssistantError.Kind.UNAUTHORIZED, r.error.kind)
    }

    @Test fun blankAnswerIsInvalid() {
        val r = run(ScriptedProvider(listOf(ok("  ")))) as OneShotResult.Err
        assertEquals(AssistantError.Kind.INVALID_RESPONSE, r.error.kind)
    }
}
