package com.expensetracker.app.capture.screen

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.expensetracker.app.ExpenseTrackerApp
import com.expensetracker.app.diagnostics.CaptureHeartbeat
import com.expensetracker.app.diagnostics.CrashLog
import com.expensetracker.core.capture.CaptureChannel
import com.expensetracker.core.capture.PaymentScreenReader
import com.expensetracker.core.capture.UpiApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Reads the "Payment Successful" screen inside PhonePe, Google Pay and Paytm, by reading the text
 * Android already exposes for those screens — the accessibility node tree — and nothing else.
 *
 * **No screenshots and no OCR, anywhere in this path.** Every label on screen is already a string
 * in the node tree; [collectText] walks that tree and collects those strings. Nothing captures a
 * bitmap, nothing decodes an image, and no image of a payment screen exists in memory, on disk,
 * or in any outbound request. Nothing read here is uploaded either: the app's only network path
 * is the Drive backup, which sends the finished transaction table and not screen text. Beyond
 * privacy,
 * it is simply the better engineering: reading strings is microseconds of work where image
 * processing would be tens of milliseconds per frame on a screen that redraws constantly.
 *
 * **Scope.** This is the most sensitive permission the app asks for, so it is narrowed in three
 * independent places, any one of which would be sufficient:
 *  1. `res/xml/accessibility_service_config.xml` declares `android:packageNames` with exactly the
 *     three UPI apps. That is enforced by the system — Android never delivers this service an
 *     event from any other app, so it cannot see the user's messages, browser or banking apps
 *     even in principle.
 *  2. [onAccessibilityEvent] re-checks the package against [UpiApp.PACKAGE_NAMES] before touching
 *     the window, in case the config is ever edited carelessly.
 *  3. [PaymentScreenReader] discards everything it reads unless the screen is a payment
 *     confirmation. Text from any other screen in those same three apps is read into a local
 *     list, found not to match, and dropped when the function returns.
 *
 * Everything it does keep goes to [ScreenCaptureCoordinator], which cross-matches it against the
 * SMS/notification channels so a payment is never logged twice.
 */
class PaymentScreenAccessibilityService : AccessibilityService() {

    /**
     * A confirmation screen fires window-content-changed on every settling label and animation
     * frame — dozens of events for one payment. Reading the tree on each would be wasted work, so
     * reads are throttled; duplicate *captures* are then caught separately by
     * [com.expensetracker.core.capture.CaptureReconciler.isDuplicateOf], since a throttle alone
     * can't tell a redraw from a second payment.
     */
    private var lastReadAtMillis = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        try {
            val packageName = event?.packageName?.toString() ?: return
            if (packageName !in UpiApp.PACKAGE_NAMES) return
            if (event.eventType !in HANDLED_EVENT_TYPES) return

            // Android delivering this event at all is the proof the health card needs: the
            // service is still bound and still scoped to this app. Recorded before the throttle
            // and before the screen is recognised, because a screen that is not a payment
            // confirmation says nothing about whether the service works.
            val heartbeatContext = applicationContext
            ExpenseTrackerApp.from(heartbeatContext).applicationScope.launch(Dispatchers.IO) {
                CaptureHeartbeat.markHeard(heartbeatContext, CaptureChannel.PAYMENT_SCREEN)
            }

            val now = System.currentTimeMillis()
            if (now - lastReadAtMillis < READ_THROTTLE_MILLIS) return
            lastReadAtMillis = now

            val root = rootInActiveWindow ?: return
            val lines = mutableListOf<String>()
            try {
                collectText(root, depth = 0, out = lines, budget = intArrayOf(MAX_NODES))
            } finally {
                recycleIfNeeded(root)
            }

            val capture = PaymentScreenReader.read(packageName, lines, now) ?: return

            // The lines are logged only for a screen that was actually recognised as a payment
            // confirmation, and only to logcat on the device — never stored, never sent. This is
            // what makes the recognition rules tunable against a real screen: if an app changes
            // its layout, this log is the evidence of what it now says.
            Log.d(ScreenCaptureCoordinator.LOG_TAG, "read ${capture.app.displayName} screen: $lines")

            val appContext = applicationContext
            val app = ExpenseTrackerApp.from(appContext)
            app.applicationScope.launch(Dispatchers.IO) {
                ScreenCaptureCoordinator.onScreenCapture(appContext, capture)
            }
        } catch (t: Throwable) {
            // This runs on the main thread of a system-bound service, driven by another app's UI.
            // One unexpected node tree must never take the process down.
            CrashLog.record(this, "PaymentScreenAccessibilityService", t)
        }
    }

    override fun onInterrupt() {
        // Nothing to interrupt: this service never speaks, vibrates or holds state between events.
    }

    /**
     * Depth-first, in tree order, so sibling order is preserved — which matters because some
     * layouts put the payee on the node *after* a bare "Paid to" heading, and
     * [PaymentScreenReader] relies on that adjacency.
     *
     * [budget] is a shared countdown rather than a plain depth limit: a node tree is supplied by
     * another app and its size is not this app's to assume. A pathological or deliberately deep
     * tree must cost a bounded amount of work, not hang the main thread.
     */
    private fun collectText(
        node: AccessibilityNodeInfo,
        depth: Int,
        out: MutableList<String>,
        budget: IntArray,
    ) {
        if (budget[0] <= 0 || out.size >= MAX_LINES) return
        budget[0]--

        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(out::add)
        // Content descriptions carry the text of icon-only and image-based labels, which is where
        // some apps put the status ("Payment successful" rendered as an image with a checkmark).
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(out::add)

        if (depth >= MAX_DEPTH) return
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            try {
                collectText(child, depth + 1, out, budget)
            } finally {
                recycleIfNeeded(child)
            }
        }
    }

    /**
     * Nodes obtained from the system must be handed back before API 33, or the service leaks a
     * little of the window's node pool on every event — and this service gets a lot of events.
     * From API 33 `recycle()` is a documented no-op, so it is skipped rather than called for form.
     */
    private fun recycleIfNeeded(node: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
        runCatching {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    private companion object {
        /** Long enough to collapse one screen's redraw storm, short enough that two quick
         * payments are both seen. */
        const val READ_THROTTLE_MILLIS = 600L

        val HANDLED_EVENT_TYPES = setOf(
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
        )

        /** Work caps for a tree this app does not own. A confirmation screen has a few dozen
         * nodes; these are an order of magnitude above that and still bounded. */
        const val MAX_NODES = 400
        const val MAX_DEPTH = 30
        const val MAX_LINES = 120
    }
}
