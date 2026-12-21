package com.noop.intervals

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Receives a JOIN workout export (fork): the email's link shared as text, or the downloaded .tcx shared
 * or opened, and hands it to [JoinTcx]. Shows no screen of its own; the outcome is a toast.
 */
class JoinTcxActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = applicationContext
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.dataString?.takeIf { it.startsWith("https://") }
        val link = JoinTcx.link(text)
        val uri: Uri? = if (link != null) null else streamOf(intent)
        if (link == null && uri == null) {
            Toast.makeText(app, "NOOP: no JOIN workout export found in what was shared", Toast.LENGTH_LONG).show()
            finish(); return
        }
        Toast.makeText(app, "NOOP: sending the JOIN workout to intervals.icu…", Toast.LENGTH_SHORT).show()
        scope.launch {
            val line = runCatching {
                val bytes = if (link != null) JoinTcx.download(link)
                else app.contentResolver.openInputStream(uri!!)?.use { it.readBytes() } ?: throw JoinException("file not readable")
                JoinTcx.import(app, bytes)
            }.getOrElse { "could not send: ${it.message ?: it.javaClass.simpleName}" }
            withContext(Dispatchers.Main) { Toast.makeText(app, "NOOP: $line", Toast.LENGTH_LONG).show() }
        }
        finish()
    }

    @Suppress("DEPRECATION")
    private fun streamOf(i: Intent): Uri? =
        (i.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri) ?: i.data?.takeIf { it.scheme == "content" || it.scheme == "file" }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
