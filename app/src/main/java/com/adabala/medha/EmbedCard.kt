package com.adabala.medha

import android.view.View
import com.adabala.medha.databinding.ActivityMainBinding
import com.adabala.medha.rag.EmbedModelStore
import com.adabala.medha.rag.EmbedModelStore.State
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.InputStream
import kotlin.concurrent.thread

/**
 * Settings, "Meaning search": one line that says how things stand, and the one
 * or two buttons that make sense just then.
 *
 * The work runs on a thread of its own, not in the activity's scope: 165 MB
 * outlast a look at another app, and the store keeps the state for whoever
 * looks next.
 */
class EmbedCard(
    private val binding: ActivityMainBinding,
    private val store: EmbedModelStore,
    private val pick: () -> Unit
) {
    private val context = binding.root.context
    private var trouble: String? = null
    private val again = Runnable { render() }

    init {
        binding.btnEmbedPick.setOnClickListener { pick() }
        binding.btnEmbedMain.setOnClickListener {
            when (store.state) {
                is State.Working -> store.cancel()
                is State.Ready -> confirmRemove()
                else -> work { store.download() }
            }
        }
        render()
    }

    /** What the server found when it tried to use the model; null when all is well. */
    fun serverSays(why: String?) {
        trouble = why?.takeIf { it.isNotBlank() }
        render()
    }

    fun picked(size: Long, open: () -> InputStream?) = work { store.take(size, open) }

    private fun work(body: () -> Unit) {
        thread(name = "embed-model") { body() }
        binding.embedText.postDelayed(again, TICK_MS)
    }

    private fun confirmRemove() {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.embed_remove_title)
            .setMessage(R.string.embed_remove_body)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.embed_remove) { _, _ -> store.remove(); trouble = null; render() }
            .show()
    }

    fun render() {
        val mb = store.model.megabytes
        val s = store.state
        val part = (store.resumable * 100 / store.model.bytes).toInt()

        binding.embedText.text = when (s) {
            is State.Working ->
                if (s.checking) context.getString(R.string.embed_checking)
                else context.getString(R.string.embed_working, s.percent, mb)
            is State.Ready -> trouble?.let { context.getString(R.string.embed_trouble, it) }
                ?: context.getString(R.string.embed_ready, mb)
            is State.Failed -> s.why
            is State.Absent ->
                if (part > 0) context.getString(R.string.embed_partial, part, mb)
                else context.getString(R.string.embed_absent, mb)
        }
        binding.embedProgress.visibility = if (s is State.Working) View.VISIBLE else View.GONE
        if (s is State.Working) binding.embedProgress.setProgressCompat(s.percent, true)

        binding.btnEmbedMain.setText(
            when {
                s is State.Working -> R.string.stop
                s is State.Ready -> R.string.embed_remove
                part > 0 -> R.string.embed_continue
                else -> R.string.embed_download
            }
        )
        binding.btnEmbedMain.isEnabled = !(s is State.Working && s.checking)
        binding.btnEmbedPick.visibility =
            if (s is State.Working || s is State.Ready) View.GONE else View.VISIBLE

        binding.embedText.removeCallbacks(again)
        if (s is State.Working) binding.embedText.postDelayed(again, TICK_MS)
    }

    private companion object { const val TICK_MS = 400L }
}
