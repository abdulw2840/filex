package com.filex.app.core.net

import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Questions a connection needs answered (trust this server? its password? a one-time code?), shown by the activity
 * over whatever screen is open. The connecting thread waits for the answer, up to 3 minutes; one question at a time.
 * Never asked from the main thread (it would wait for a dialog it blocks): there the answer is "no".
 */
class RemotePrompt : RemoteFileSystem.Asker {
    sealed interface Ask {
        val serverId: String
        val serverName: String

        data class Trust(val ask: TrustAsk, val answer: CompletableDeferred<Boolean>) : Ask {
            override val serverId get() = ask.serverId
            override val serverName get() = ask.serverName
        }

        data class Password(
            override val serverId: String,
            override val serverName: String,
            val user: String,
            val wrong: Boolean,
            val answer: CompletableDeferred<String?>,
        ) : Ask

        data class Question(
            override val serverId: String,
            override val serverName: String,
            val prompt: String,
            val echo: Boolean,
            val answer: CompletableDeferred<String?>,
        ) : Ask
    }

    private val _current = MutableStateFlow<Ask?>(null)
    val current: StateFlow<Ask?> = _current.asStateFlow()
    private val one = Any()

    override fun trust(ask: TrustAsk): Boolean = wait<Boolean> { Ask.Trust(ask, it) } ?: false

    override fun password(server: RemoteServer, wrong: Boolean): String? =
        wait<String?> { Ask.Password(server.id, server.title, if (server.protocol.isFtp && server.anonymous) "anonymous" else server.user, wrong, it) }

    override fun question(server: RemoteServer, prompt: String, echo: Boolean): String? =
        // Shorter than the others: a server hangs up when a login takes too long (OpenSSH after two minutes).
        wait<String?>(110_000) { Ask.Question(server.id, server.title, prompt, echo, it) }

    /** The user gave up on connecting to [serverId]: its question on screen is answered with "no". Another server's stays. */
    fun dismiss(serverId: String) {
        when (val a = _current.value?.takeIf { it.serverId == serverId }) {
            is Ask.Trust -> a.answer.complete(false)
            is Ask.Password -> a.answer.complete(null)
            is Ask.Question -> a.answer.complete(null)
            null -> Unit
        }
    }

    private fun <T> wait(ms: Long = 180_000, make: (CompletableDeferred<T>) -> Ask): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        synchronized(one) {
            val answer = CompletableDeferred<T>()
            val ask = make(answer)
            _current.value = ask
            try {
                return runBlocking { withTimeoutOrNull(ms) { answer.await() } }
            } finally {
                _current.compareAndSet(ask, null)
            }
        }
    }
}
