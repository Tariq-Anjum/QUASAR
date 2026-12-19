package dev.localnotes.system

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

open class TermuxError(message: String) : IOException(message)
class SignInNeeded : TermuxError("Sign in first: Settings, then Connections.")
class ResponseTooLarge(message: String) : TermuxError(message)

/**
 * Runs assets/bridge.sh inside Termux, where the AI tools and rclone (OneDrive) live with their own sign-ins.
 * Termux only accepts this from apps the user gave its "run commands" permission. Answers come back through a
 * socket that only this phone can reach, opened for one request and guarded by a random pass.
 */
class Termux(private val context: Context) {
    enum class State { MISSING, NOT_ALLOWED, READY }

    fun state(): State = when {
        context.packageManager.getLaunchIntentForPackage(PACKAGE) == null -> State.MISSING
        context.checkSelfPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED -> State.NOT_ALLOWED
        else -> State.READY
    }

    private val script by lazy { context.assets.open("bridge.sh").bufferedReader().use { it.readText() } }

    suspend fun text(request: String, what: String = "", input: String = "", seconds: Int = 60): String =
        run(request, what, input, seconds) {
            val bytes = it.readNBytes(MAX_TEXT + 1)
            if (bytes.size > MAX_TEXT) throw ResponseTooLarge("The answer is too large to open here.")
            bytes.toString(Charsets.UTF_8)
        }

    /** [read] gets the answer as it arrives; its result counts only if Termux also says the request went well. */
    suspend fun <T> run(request: String, what: String, input: String, seconds: Int, read: (InputStream) -> T): T = withContext(Dispatchers.IO) {
        when (state()) {
            State.MISSING -> throw TermuxError("Termux isn't installed. Settings, then Connections, shows how.")
            State.NOT_ALLOWED -> throw TermuxError("QUASAR may not use Termux yet. Allow it in Settings, then Connections.")
            State.READY -> Unit
        }
        val pass = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        val id = ids.incrementAndGet()
        val done = CompletableDeferred<Bundle>().also { waiting[id] = it }
        val result = resultIntent(id)
        try {
            ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).use { server ->
                val active = AtomicReference<Socket?>()
                val tooLarge = CompletableDeferred<ResponseTooLarge>()
                coroutineScope {
                    val answer = async {
                        runCatching {
                            accept(server, active, pass).use {
                                try {
                                    read(it.getInputStream())
                                } catch (e: ResponseTooLarge) {
                                    // Closing the socket can make Termux report a failed command.
                                    tooLarge.complete(e)
                                    throw e
                                }
                            }
                        }
                    }
                    try {
                        val received = withTimeoutOrNull(seconds * 1000L) {
                            start(arrayOf(server.localPort.toString(), pass, request, what), input, result, seconds)
                            select<Unit> {
                                tooLarge.onAwait { throw it }
                                done.onAwait { problem(it)?.let { error -> throw error } }
                            }
                            answer.await()
                        } ?: throw TermuxError("That took too long. Check your internet and try again.")
                        received.getOrThrow()
                    } finally {
                        server.close()
                        active.getAndSet(null)?.close()
                    }
                }
            }
        } finally {
            waiting.remove(id)
            result.cancel()
        }
    }

    /** Opens Termux itself, for the sign-in pages that need the user. */
    fun signIn(what: String) {
        start(arrayOf("0", "-", "login", what), "", result = null)
        context.packageManager.getLaunchIntentForPackage(PACKAGE)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun problem(result: Bundle): TermuxError? {
        val refused = result.getString("errmsg").orEmpty()
        val said = result.getString("stderr").orEmpty().trim()
        return when {
            "allow-external-apps" in refused -> TermuxError("Termux doesn't let other apps in yet. Run the setup line in Settings, then Connections.")
            result.getInt("err", -1) != -1 -> TermuxError("Termux couldn't start. Open it once and try again.")
            result.getInt("exitCode", 1) == 0 -> null
            said == "SIGN_IN" -> SignInNeeded()
            said == "NOT_INSTALLED" -> TermuxError("This tool isn't installed in Termux. Run the setup line in Connections.")
            said == "NO_SPACE" -> TermuxError("There's no room for the answer on this phone.")
            result.getInt("exitCode") == 124 -> TermuxError("That took too long. Check your internet and try again.")
            else -> TermuxError("The tool couldn't answer. Check your connection and try again.")
        }
    }

    private fun start(args: Array<String>, input: String, result: PendingIntent?, seconds: Int = 0) {
        val bash = "$BIN/bash"
        val command = arrayOf("-c", script, "quasar") + args
        val arguments = if (result == null) command else arrayOf("-k", "2s", "${seconds}s", bash) + command
        val intent = Intent("com.termux.RUN_COMMAND").setClassName(PACKAGE, "com.termux.app.RunCommandService")
            .putExtra("com.termux.RUN_COMMAND_PATH", if (result == null) bash else "$BIN/timeout")
            .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arguments)
            .putExtra("com.termux.RUN_COMMAND_BACKGROUND", result != null)
            .putExtra("com.termux.RUN_COMMAND_COMMAND_LABEL", "QUASAR")
        if (result != null) intent.putExtra("com.termux.RUN_COMMAND_STDIN", input).putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", result)
        try {
            context.startForegroundService(intent)
        } catch (e: RuntimeException) { // blocked by the phone's battery manager, or permission taken away
            throw TermuxError("The phone didn't let QUASAR start Termux. Open Termux once, then try again.").apply { initCause(e) }
        }
    }

    // Mutable because Termux adds the result to it; explicit, so only our own receiver can get it.
    private fun resultIntent(id: Int) = PendingIntent.getBroadcast(
        context, id, Intent(context, TermuxResultReceiver::class.java).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_MUTABLE,
    )

    /** Another app could knock on this port too; only the one that knows the pass is let in. */
    private fun accept(server: ServerSocket, active: AtomicReference<Socket?>, pass: String): Socket {
        val expected = "$pass\n".toByteArray()
        while (true) {
            val socket = server.accept()
            active.set(socket)
            if (server.isClosed) {
                socket.close()
                throw IOException("Request ended")
            }
            val ok = runCatching {
                // A slow or unauthenticated peer gets only a short turn on the port.
                val deadline = System.nanoTime() + 250_000_000L
                val input = socket.getInputStream()
                val first = ByteArray(expected.size)
                for (i in first.indices) {
                    val left = (deadline - System.nanoTime()) / 1_000_000
                    if (left <= 0) return@runCatching false
                    socket.soTimeout = left.toInt()
                    val value = input.read()
                    if (value < 0) return@runCatching false
                    first[i] = value.toByte()
                }
                MessageDigest.isEqual(first, expected)
            }.getOrDefault(false)
            if (ok) {
                socket.soTimeout = 0
                return socket
            }
            socket.close()
        }
    }

    companion object {
        private const val BIN = "/data/data/com.termux/files/usr/bin"
        private const val MAX_TEXT = 4_000_000
        const val PACKAGE = "com.termux"
        const val PERMISSION = "com.termux.permission.RUN_COMMAND"
        internal const val EXTRA_ID = "id"
        private val ids = AtomicInteger((System.currentTimeMillis() and 0xFFFFFF).toInt())
        internal val waiting = ConcurrentHashMap<Int, CompletableDeferred<Bundle>>()
    }
}

/** Termux reports here when a request has ended. */
class TermuxResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Termux.waiting[intent.getIntExtra(Termux.EXTRA_ID, 0)]?.complete(intent.getBundleExtra("result") ?: Bundle())
    }
}
