package com.emir.gym.assistant

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface OneShotResult {
    data class Ok(val text: String) : OneShotResult
    data class Err(val error: AssistantError) : OneShotResult
}

/**
 * Tek seferlik, aracsiz, sohbete yazilmayan istek (ornegin haftalik degerlendirme). Mevcut saglayici katmani,
 * gunluk sinir (Quota) ve hata eslemesi aynen kullanilir; 1 istek SAYILIR. Saf JVM'de test edilebilir.
 */
object OneShot {
    const val MAX_TOKENS = 700

    const val WEEKLY_SYSTEM =
        "Sporcu için kısa, somut haftalık değerlendirme yaz. Türkçe yaz, en çok 6 kısa madde. " +
            "Tıbbi tavsiye verme. Verilen sayıların dışında veri uydurma."

    suspend fun run(
        cfg: AssistantConfig,
        key: String?,
        usage: UsageStore,
        makeProvider: (AssistantConfig, String) -> LlmProvider,
        debuggable: Boolean,
        system: String,
        prompt: String,
        maxTokens: Int = MAX_TOKENS,
    ): OneShotResult {
        try {
            if (key == null) return OneShotResult.Err(ErrorMapper.noKey())
            if (cfg.model.isBlank()) return OneShotResult.Err(ErrorMapper.badConfig("Model adı girilmemiş. Model adını yaz."))
            if (cfg.provider == ProviderId.OPENAI_COMPAT) {
                UrlPolicy.check(cfg.baseUrl, debuggable)?.let { return OneShotResult.Err(ErrorMapper.badConfig(it)) }
            }
            // Sinirda istek ATILMAZ.
            if (!usage.tryAcquire(cfg.provider, cfg.dailyLimit)) return OneShotResult.Err(ErrorMapper.daily())
            val provider = makeProvider(cfg, key)
            val r = withContext(Dispatchers.IO) {
                provider.complete(
                    LlmRequest(
                        model = cfg.model,
                        system = system,
                        messages = listOf(ChatMessage(Role.USER, listOf(Block.Text(prompt)))),
                        tools = emptyList(),
                        maxTokens = maxTokens,
                        effort = if (cfg.provider == ProviderId.ANTHROPIC) "low" else null,
                    )
                )
            }
            return when (r.status) {
                Status.ERROR, Status.REFUSED -> OneShotResult.Err(r.error ?: ErrorMapper.invalid())
                Status.MAX_TOKENS -> if (r.text.isNotBlank()) OneShotResult.Ok(r.text.trim()) else OneShotResult.Err(ErrorMapper.truncated())
                Status.COMPLETED -> if (r.text.isNotBlank()) OneShotResult.Ok(r.text.trim()) else OneShotResult.Err(ErrorMapper.invalid())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return OneShotResult.Err(ErrorMapper.fromThrowable(e))
        }
    }
}
