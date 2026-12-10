package net.programmierecke.radiodroid2.signals

import android.content.Context
import android.os.Build
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.summarization.Summarization
import com.google.mlkit.genai.summarization.SummarizationRequest
import com.google.mlkit.genai.summarization.Summarizer
import com.google.mlkit.genai.summarization.SummarizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

internal object ArticleSummaries {
    suspend fun available(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 26) return@withContext false
        runCatching {
            val client = client(context)
            try {
                client.checkFeatureStatus().get(5, TimeUnit.SECONDS) == FeatureStatus.AVAILABLE
            } finally {
                client.close()
            }
        }.getOrDefault(false)
    }

    suspend fun summarize(context: Context, article: String): String? = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 26) return@withContext null
        runCatching {
            val client = client(context)
            try {
                if (client.checkFeatureStatus().get(5, TimeUnit.SECONDS) != FeatureStatus.AVAILABLE) null
                else client.runInference(SummarizationRequest.builder(article.take(10_000)).build())
                    .get(30, TimeUnit.SECONDS).summary
            } finally {
                client.close()
            }
        }.getOrNull()
    }

    private fun client(context: Context): Summarizer {
        val language = when (context.resources.configuration.locales[0].language) {
            "ja" -> SummarizerOptions.Language.JAPANESE
            "ko" -> SummarizerOptions.Language.KOREAN
            else -> SummarizerOptions.Language.ENGLISH
        }
        return Summarization.getClient(SummarizerOptions.builder(context.applicationContext)
            .setInputType(SummarizerOptions.InputType.ARTICLE)
            .setOutputType(SummarizerOptions.OutputType.THREE_BULLETS)
            .setLanguage(language).build())
    }
}
