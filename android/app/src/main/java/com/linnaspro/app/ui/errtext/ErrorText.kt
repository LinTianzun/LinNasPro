package com.linnaspro.app.ui.errtext

import android.content.Context
import android.util.Log
import com.linnaspro.app.ApiException
import com.linnaspro.app.R
import com.linnaspro.app.LockoutException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Unified "friendly message + optional detail" error layer.
 *
 * Goal: the raw `e.message` (English / server-passed text / stack fragment) is **not shown
 * directly**. Callers get a short user-facing Chinese message via [friendlyText] (from
 * res/values/errors.xml, entries all prefixed `err_`); the raw message only goes to the log
 * (logcat, per repo convention) via [logError], and can be surfaced as a "detail" entry
 * through [detail] when needed.
 *
 * Layering rules (consistent with repo guards):
 *  - Kotlin file contains **no Chinese literals** (I18nGuardTest baseline for new files is 0);
 *    all text comes from resource ids.
 *  - No hardcoded colors / no new bare sp literals.
 *  - Does not run Gradle directly.
 */
object ErrorText {

    private const val TAG = "ErrorText"

    // ---------- mapping ----------

    /** Network timeout. */
    fun isTimeout(e: Throwable): Boolean =
        e is SocketTimeoutException ||
            e is java.net.SocketException && e.message?.contains("timeout", ignoreCase = true) == true

    /** Connection failure / server unreachable. */
    fun isConnectFailed(e: Throwable): Boolean =
        e is ConnectException ||
            e is UnknownHostException ||
            e is java.net.SocketException && e.message?.contains("Connection refused", ignoreCase = true) == true

    /** Server 5xx or 429 (rate limited). */
    fun isServerUnavailable(e: Throwable): Boolean =
        (e as? ApiException)?.code?.let { it >= 500 || it == 429 } == true

    /** Request too frequent (429). */
    fun isRateLimited(e: Throwable): Boolean =
        (e as? ApiException)?.code == 429 || e is LockoutException

    // ---------- public API ----------

    /**
     * Short user-facing Chinese message.
     *
     * [fallbackRes] is the scenario's own fallback text (e.g. "cannot load alert list");
     * mapped to a concrete error category a generic message is used, otherwise it falls back
     * to [fallbackRes].
     *
     * The raw `e.message` is not part of the return; to show detail call [detail].
     */
    fun friendlyText(
        context: Context,
        e: Throwable,
        fallbackRes: Int,
    ): String = when {
        isTimeout(e) -> context.getString(R.string.err_network_timeout)
        isConnectFailed(e) -> context.getString(R.string.err_connect_failed)
        isRateLimited(e) -> context.getString(R.string.err_rate_limited)
        isServerUnavailable(e) -> context.getString(R.string.err_server_unavailable)
        else -> context.getString(fallbackRes)
    }

    /**
     * Short reason text suitable for templates like "xxx failed: %1$s" (P2-1).
     *
     * Unlike [friendlyText] this has no per-screen fallback: known network errors map to the
     * friendly entries in errors.xml, short server-side business messages (ApiException 4xx)
     * are kept as-is, and every other raw exception text (e.g. SocketTimeoutException) is only
     * sent to the log and never returned.
     */
    fun reason(context: Context, e: Throwable): String {
        logError(e)
        return when {
            isTimeout(e) -> context.getString(R.string.err_network_timeout)
            isConnectFailed(e) -> context.getString(R.string.err_connect_failed)
            isRateLimited(e) -> context.getString(R.string.err_rate_limited)
            isServerUnavailable(e) -> context.getString(R.string.err_server_unavailable)
            else -> {
                val apiMsg = (e as? ApiException)?.message?.trim().orEmpty()
                if (apiMsg.isNotEmpty() && apiMsg.length <= 80 &&
                    !apiMsg.contains("Exception") && !apiMsg.startsWith("java.") && !apiMsg.startsWith("okhttp")
                ) {
                    apiMsg
                } else {
                    context.getString(R.string.err_generic)
                }
            }
        }
    }

    /**
     * Context-free overload for services / background threads: borrows the app singleton to
     * resolve strings. Falls back to a short neutral token when the app is not initialised yet.
     */
    fun reason(e: Throwable): String {
        val ctx = com.linnaspro.app.LinNasProApp.instance
        return if (ctx != null) reason(ctx, e) else { logError(e); "error" }
    }

    /**
     * "Detail" entry: the raw original info (usually not shown directly; only via a dialog).
     * Empty string means there is no showable detail.
     */
    fun detail(e: Throwable): String = e.message?.takeIf { it.isNotBlank() } ?: ""

    /**
     * Writes the raw exception to the log (logcat), **not** to UI. Repo convention uses [Log];
     * disk persistence is carried by system logcat, separate from the in-app crash `crash.txt`.
     */
    fun logError(e: Throwable) {
        Log.w(TAG, "request failed: ${e.message ?: e.javaClass.simpleName}", e)
    }
}
