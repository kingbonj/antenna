package net.programmierecke.radiodroid2.signals

import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.format.DateUtils
import android.text.method.LinkMovementMethod
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.squareup.picasso.Callback
import com.squareup.picasso.Picasso
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.programmierecke.radiodroid2.ActivityMain
import net.programmierecke.radiodroid2.R
import net.programmierecke.radiodroid2.SubscriptionNotifications
import net.programmierecke.radiodroid2.sharing.PlaybackShare
import java.text.BreakIterator

class SignalArticleFragment : Fragment(R.layout.fragment_signal_article) {
    private lateinit var model: Signals
    private var article: SignalArticle? = null
    private var snapshot: OfflineArticle? = null
    private var job: Job? = null
    private var engine: TextToSpeech? = null
    private var audio: AudioManager? = null
    private var focus: AudioFocusRequest? = null
    private val focusChange = AudioManager.OnAudioFocusChangeListener { change ->
        if (change < 0) engine?.stop()
    }
    private var cachedSummary: Pair<String, String>? = null
    private val artworkTag = Any()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        model = Signals.get(requireContext())
        val id = requireArguments().getString(ID).orEmpty()
        viewLifecycleOwner.lifecycleScope.launch {
            val item = withContext(Dispatchers.IO) {
                model.store.article(id)?.also { model.store.markRead(id, true) }
            }
            if (item == null) {
                view.findViewById<TextView>(R.id.signalArticleTitle).setText(R.string.signals_article_missing)
                return@launch
            }
            article = item
            snapshot = model.saved(item.id)
            val updates = SubscriptionNotifications.get(requireContext())
            updates.inbox.markRead(id)
            updates.refreshDeviceNotifications()
            model.changed()
            display(item)
            val related = withContext(Dispatchers.IO) { model.store.related(item) }
            displayRelated(related)
        }
    }

    private suspend fun display(item: SignalArticle) {
        val view = requireView()
        view.findViewById<TextView>(R.id.signalArticleTitle).text = item.title
        val date = DateUtils.formatDateTime(requireContext(), item.date,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR)
        view.findViewById<TextView>(R.id.signalArticlePublisher).text =
            listOf(item.publisher, date, if (item.updatedAt > 0) getString(R.string.signals_updated) else "")
                .filter { it.isNotBlank() }.joinToString(" · ")
        val saved = snapshot
        val html = saved?.html ?: item.html
        val body = view.findViewById<TextView>(R.id.signalArticleBody)
        body.text = withContext(Dispatchers.Default) {
            when {
                html.isNotBlank() -> SignalArticleText.formatted(html)
                // Older text downloads flattened the markup. The feed copy may still have those paragraphs.
                saved != null && !saved.full && '\n' !in saved.text && saved.text == item.text && item.html.isNotBlank() ->
                    SignalArticleText.plain(item.html).ifBlank { saved.text }
                else -> saved?.text ?: item.text
            }
        }
        body.movementMethod = LinkMovementMethod.getInstance()
        displayImages(view, item, saved)
        view.findViewById<TextView>(R.id.signalArticleNotice).apply {
            setText(when {
                item.isPageUpdate -> R.string.signals_summary_changes
                saved?.full == true -> R.string.signals_offline_ready
                else -> R.string.signals_excerpt
            })
        }
        view.findViewById<View>(R.id.signalArticleRevision).apply {
            isVisible = item.previous.isNotEmpty()
            setOnClickListener {
                MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.signals_earlier_version)
                    .setMessage(item.previous).setPositiveButton(android.R.string.ok, null).show()
            }
        }
        requireActivity().invalidateOptionsMenu()
    }

    private suspend fun displayImages(view: View, item: SignalArticle, saved: OfflineArticle?) {
        val picasso = Picasso.get()
        picasso.cancelTag(artworkTag)
        val lead = view.findViewById<ImageView>(R.id.signalArticleLead)
        lead.isVisible = false
        lead.setImageDrawable(null)
        val gallery = view.findViewById<LinearLayout>(R.id.signalArticleImages)
        gallery.removeAllViews()
        val pictures = withContext(Dispatchers.Default) {
            val html = saved?.html?.takeIf(String::isNotBlank) ?: item.html
            val advertised = SignalFeedClient.articleImages(html, item.image)
            val savedUrls = saved?.images?.keys.orEmpty()
            val urls = (advertised.filter { it in savedUrls } + savedUrls + advertised).distinct()
            urls.take(4).map { address ->
                address to saved?.images?.get(address)?.let { SignalArtwork.decode(it, 1280) }
            }
        }
        pictures.forEachIndexed { index, (address, bitmap) ->
            val target = if (index == 0) lead else ImageView(view.context).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT)
                adjustViewBounds = true
                isVisible = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                gallery.addView(this)
            }
            if (bitmap != null) {
                target.setImageBitmap(bitmap)
                target.isVisible = true
            } else {
                picasso.load(address).tag(artworkTag).resize(1280, 1280).centerInside().onlyScaleDown().into(target,
                    object : Callback {
                        override fun onSuccess() { target.isVisible = true }
                        override fun onError(error: Exception) { target.isVisible = false }
                    })
            }
        }
    }

    private fun displayRelated(items: List<SignalArticle>) {
        val list = requireView().findViewById<LinearLayout>(R.id.signalArticleRelated)
        list.removeAllViews()
        if (items.isEmpty()) return
        list.addView(TextView(requireContext()).apply {
            setText(R.string.signals_related)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_MaterialComponents_Subtitle1)
        })
        for (item in items) {
            list.addView(MaterialButton(requireContext(), null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                text = "${item.title} · ${item.publisher}"
                setOnClickListener { (requireActivity() as ActivityMain).openPage(forId(item.id)) }
            })
        }
    }

    fun hasArticle() = article != null
    fun hasLink() = !article?.url.isNullOrEmpty()
    fun isSaved() = snapshot != null
    fun canSummarize() = article != null && bodyText().isNotBlank()

    fun share() {
        val item = article ?: return
        PlaybackShare.show(requireContext(), item.title, item.url)
    }

    fun openBrowser() {
        val url = article?.url?.takeIf(String::isNotBlank) ?: return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            toast(R.string.signals_request_failed)
        }
    }

    fun toggleOffline() {
        val item = article ?: return
        runAction {
            if (snapshot != null) model.removeOffline(item.id)
            else if (!model.save(item.id, true)) toast(R.string.signals_save_failed)
            snapshot = model.saved(item.id)
            display(item)
        }
    }

    fun summarize() = runAction {
        val item = article ?: return@runAction
        val text = if (item.isPageUpdate) item.text else bodyText()
        if (text.isBlank()) {
            toast(R.string.signals_summary_unavailable)
            return@runAction
        }
        val prefs = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val summary = if (text.length > 400 && prefs.getBoolean("signals_local_summary", true)) {
            cachedSummary?.takeIf { it.first == text }?.second ?: ArticleSummaries.summarize(requireContext(), text)
                ?.takeIf(String::isNotBlank)?.also { cachedSummary = text to it }
        } else null
        val title = when {
            summary != null -> R.string.signals_summary_title
            item.isPageUpdate -> R.string.signals_summary_changes
            else -> R.string.signals_summary_excerpts
        }
        val scope = if (item.isPageUpdate) R.string.signals_summary_diff_text else R.string.signals_summary_feed_text
        val body = summary ?: if (item.isPageUpdate) item.text else keyExcerpts(text)
        val message = if (item.isPageUpdate || snapshot?.full != true) getString(scope) + "\n\n" + body else body
        MaterialAlertDialogBuilder(requireContext()).setTitle(title).setMessage(message)
            .setPositiveButton(android.R.string.ok, null).show()
    }

    private fun keyExcerpts(text: String): String {
        val sample = text.take(6000)
        val sentences = BreakIterator.getSentenceInstance(resources.configuration.locales[0]).apply { setText(sample) }
        val excerpts = mutableListOf<String>()
        var start = sentences.first()
        var end = sentences.next()
        while (end != BreakIterator.DONE && excerpts.size < 3) {
            val sentence = sample.substring(start, end).trim()
            if (sentence.length >= 24) excerpts.add(sentence.take(450))
            start = end
            end = sentences.next()
        }
        return excerpts.ifEmpty { listOf(sample.trim().take(450)) }.joinToString("\n\n") { "• $it" }
    }

    private fun runAction(action: suspend () -> Unit) {
        if (job?.isActive == true) return
        val progress = requireView().findViewById<View>(R.id.signalArticleProgress)
        job = viewLifecycleOwner.lifecycleScope.launch {
            progress.isVisible = true
            try {
                action()
            } finally {
                progress.isVisible = false
            }
        }
    }

    fun listen() {
        val text = bodyText()
        if (text.isBlank()) return
        if (engine != null) {
            stopReading()
            return
        }
        engine = TextToSpeech(requireContext().applicationContext) { result ->
            activity?.runOnUiThread {
                if (view == null || engine == null) return@runOnUiThread
                if (result != TextToSpeech.SUCCESS || !speak(text)) {
                    stopReading()
                    toast(R.string.signals_no_voice)
                }
            }
        }
    }

    private fun speak(text: String): Boolean {
        val tts = engine ?: return false
        val language = resources.configuration.locales[0]
        val voice = tts.voices?.filter { !it.isNetworkConnectionRequired && it.locale.language == language.language }
            ?.maxByOrNull { it.quality } ?: return false
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val manager = requireContext().getSystemService(AudioManager::class.java)
        audio = manager
        val result = if (Build.VERSION.SDK_INT >= 26) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attributes).setOnAudioFocusChangeListener(focusChange).build()
            focus = request
            manager.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            manager.requestAudioFocus(focusChange, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        }
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        tts.voice = voice
        tts.setAudioAttributes(attributes)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = Unit
            override fun onDone(utteranceId: String) {
                if (utteranceId == "last") activity?.runOnUiThread { stopReading() }
            }
            override fun onError(utteranceId: String) {
                activity?.runOnUiThread { stopReading() }
            }
        })
        val snippets = mutableListOf<String>()
        var remaining = text
        while (remaining.isNotBlank()) {
            val boundary = remaining.take(3000)
            val end = if (boundary.length == remaining.length) boundary.length
                else boundary.lastIndexOf(' ').takeIf { it > 0 } ?: boundary.length
            snippets += remaining.substring(0, end)
            remaining = remaining.substring(end).trimStart()
        }
        snippets.forEachIndexed { index, snippet ->
            val id = if (index == snippets.lastIndex) "last" else "part-$index"
            tts.speak(snippet, if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id)
        }
        requireActivity().invalidateOptionsMenu()
        return true
    }

    fun isListening() = engine != null

    private fun stopReading() {
        engine?.stop()
        engine?.shutdown()
        engine = null
        if (Build.VERSION.SDK_INT >= 26) focus?.let { audio?.abandonAudioFocusRequest(it) }
        else {
            @Suppress("DEPRECATION")
            audio?.abandonAudioFocus(focusChange)
        }
        focus = null
        audio = null
        activity?.invalidateOptionsMenu()
    }

    override fun onDestroyView() {
        Picasso.get().cancelTag(artworkTag)
        stopReading()
        article = null
        snapshot = null
        cachedSummary = null
        super.onDestroyView()
    }

    private fun bodyText() = snapshot?.text ?: article?.text.orEmpty()
    private fun toast(resource: Int) = Toast.makeText(requireContext(), resource, Toast.LENGTH_SHORT).show()

    companion object {
        private const val ID = "signal_article"

        @JvmStatic fun forId(id: String) = SignalArticleFragment().apply {
            arguments = Bundle().apply { putString(ID, id) }
        }
    }
}
