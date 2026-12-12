package com.smnexstudio.panelglass.feature.browser

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.ContextWrapper
import android.os.Message
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebView
import com.smnexstudio.panelglass.core.ui.R as UiR

/** Keep Reader navigation policy while giving sites a real, browser-worded leave confirmation. */
internal class ReaderChromeClient(
    private val onNewWindow: (WebView, Boolean, Message?) -> Boolean,
    private val onProgress: (Int) -> Unit,
) : WebChromeClient() {
    private val siteLeave = SiteLeavePrompt()

    fun clearSiteLeave(continueNavigation: Boolean) = siteLeave.close(continueNavigation)
    override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean =
        view != null && onNewWindow(view, isUserGesture, resultMsg)

    override fun onJsBeforeUnload(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
        if (result == null) return true
        siteLeave.ask(view?.context, onLeave = { result.confirm() }, onStay = { result.cancel() })
        return true
    }

    override fun onProgressChanged(view: WebView?, newProgress: Int) = onProgress(newProgress)
}

/** Owns at most one pending WebView result and native dialog for the current Reader host. */
internal class SiteLeavePrompt {
    private var current: ((Boolean) -> Unit)? = null

    fun close(continueNavigation: Boolean) { current?.invoke(continueNavigation) }

    fun ask(context: Context?, onLeave: () -> Unit, onStay: () -> Unit) {
        // A newer callback has replaced the older navigation. The old dialog cannot answer the new one.
        close(continueNavigation = false)
        var host = context
        while (host is ContextWrapper && host !is Activity) {
            val base = host.baseContext
            if (base === host) break
            host = base
        }
        // Without a usable window, do not trap the user on a page that always asks.
        if (host !is Activity || host.isFinishing || host.isDestroyed) { onLeave(); return }

        var dialog: AlertDialog? = null
        var answered = false
        fun answer(leave: Boolean) {
            if (answered) return
            answered = true
            current = null
            dialog?.setOnDismissListener(null)
            dialog?.dismiss()
            if (leave) onLeave() else onStay()
        }
        current = ::answer
        try {
            // The website cannot choose the dialog wording. Dismissing it without choosing Leave stays on the page.
            val opened = AlertDialog.Builder(host)
                .setTitle(UiR.string.reader_site_leave_title)
                .setMessage(UiR.string.reader_site_leave_body)
                .setNegativeButton(UiR.string.reader_site_stay) { _, _ -> answer(false) }
                .setPositiveButton(UiR.string.reader_site_leave) { _, _ -> answer(true) }
                .setOnDismissListener { answer(false) }
                .create()
            dialog = opened
            opened.show()
        } catch (_: android.view.WindowManager.BadTokenException) {
            answer(true)
        }
    }
}
