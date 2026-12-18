package dev.localnotes.system

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

open class TermuxError(message: String) : IOException(message)
class SignInNeeded : TermuxError("Sign in first: Settings, then Connections.")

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
        run(request, what, input, seconds) { it.readBytes().toString(Charsets.UTF_8) }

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
        try {
            ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
                coroutineScope {
                    var line: Socket? = null
                    val answer = async { runCatching { accept(server, pass).let { line = it; read(it.getInputStream()) } } }
                    try {
                        start(arrayOf(server.localPort.toString(), pass, request, what), input, result = resultIntent(id))
                        problem(withTimeout(seconds * 1000L) { done.await() })?.let { throw it }
                        withTimeout(30_000) { answer.await() }.getOrThrow()
                    } finally { // a waiting socket only lets go when it is closed
                        server.close()
                        line?.close()
                    }
                }
            }
        } catch (_: TimeoutCancellationException) {
            throw TermuxError("That took too long. Check your internet and try again.")
        } finally {
            waiting.remove(id)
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
            result.getInt("err", -1) != -1 -> TermuxError(refused.take(300).ifBlank { "Termux couldn't start." })
            result.getInt("exitCode", 1) == 0 -> null
            said.endsWith("SIGN_IN") -> SignInNeeded()
            else -> TermuxError(said.takeLast(300).ifBlank { "Termux gave no answer." })
        }
    }

    private fun start(args: Array<String>, input: String, result: PendingIntent?) {
        val intent = Intent("com.termux.RUN_COMMAND").setClassName(PACKAGE, "com.termux.app.RunCommandService")
            .putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", script, "quasar") + args)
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
    private fun accept(server: ServerSocket, pass: String): Socket {
        while (true) {
            val socket: Socket = server.accept()
            val ok = runCatching {
                socket.soTimeout = 3_000
                val first = ByteArray(pass.length + 1)
                var n = 0
                while (n < first.size) { val r = socket.getInputStream().read(first, n, first.size - n); if (r < 0) break; n += r }
                MessageDigest.isEqual(first, "$pass\n".toByteArray())
            }.getOrDefault(false)
            if (ok) { socket.soTimeout = 0; return socket }
            socket.close()
        }
    }

    companion object {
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
