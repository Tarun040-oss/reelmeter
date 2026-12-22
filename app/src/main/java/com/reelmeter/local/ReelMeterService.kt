package com.reelmeter.local

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.security.MessageDigest
import java.util.ArrayDeque

/**
 * Privacy-first AccessibilityService:
 * 1. Strictly scoped to YouTube and Instagram via XML packageNames filter.
 * 2. Detects when the Shorts or Reels viewer is actively open.
 * 3. Counts scroll transitions in real time using a short in-memory SHA-256
 *    fingerprint of visible viewer labels. Raw text is NEVER saved or transmitted.
 * 4. Shows/hides the draggable FloatingCounterManager overlay automatically.
 */
class ReelMeterService : AccessibilityService() {

    private lateinit var store: CountStore
    private lateinit var overlayManager: FloatingCounterManager

    private val handler = Handler(Looper.getMainLooper())
    private val recentFingerprints = ArrayDeque<String>()

    private var activePlatform: Platform? = null
    private var lastAnalyzedAtMs = 0L
    private var lastCountedAtMs = 0L
    private var pendingHideRunnable: Runnable? = null

    private val trackYouTube = true
    private val trackInstagram = true
    private val countCooldownMs = 650L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        store = CountStore(this)
        overlayManager = FloatingCounterManager(this, store)

        if (!store.isAutoHideEnabled() && overlayManager.canDrawOverlays()) {
            overlayManager.show(store.getTodayCount(), null, animateIncrement = false)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkgName = event.packageName?.toString() ?: return

        // Ignore ReelMeter itself so tapping the overlay never hides or double-counts
        if (pkgName == packageName) return

        val candidate = when {
            trackYouTube && pkgName == YOUTUBE_PACKAGE -> Platform.SHORTS
            trackInstagram && pkgName == INSTAGRAM_PACKAGE -> Platform.REELS
            else -> null
        }

        if (candidate == null) {
            if (store.isAutoHideEnabled()) {
                scheduleHide()
            }
            return
        }

        // Throttle high-frequency content updates to preserve battery
        val now = SystemClock.elapsedRealtime()
        val isContentOnly = event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        if (isContentOnly && now - lastAnalyzedAtMs < CONTENT_THROTTLE_MS) {
            return
        }
        lastAnalyzedAtMs = now

        val root = rootInActiveWindow ?: return
        val snapshot = inspectNodeTree(root, candidate)

        if (!snapshot.isShortVideoScreen) {
            if (store.isAutoHideEnabled()) {
                scheduleHide()
            }
            return
        }

        cancelPendingHide()
        val enteringViewer = activePlatform != candidate
        activePlatform = candidate

        if (enteringViewer) {
            overlayManager.show(store.getTodayCount(), candidate, animateIncrement = false)
        } else {
            overlayManager.updateIfVisible(store.getTodayCount(), candidate, animateIncrement = false)
        }

        // Compute short SHA-256 fingerprint in memory; raw text is discarded immediately
        val fingerprint = snapshot.fingerprint
        if (fingerprint.isNullOrEmpty()) return

        val isScrollOrEntry =
            enteringViewer ||
                event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
                event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED

        if (!isScrollOrEntry && snapshot.isSameAsLast(recentFingerprints.peekLast())) {
            return
        }

        if (recentFingerprints.contains(fingerprint)) {
            return
        }

        if (now - lastCountedAtMs < countCooldownMs && !enteringViewer) {
            return
        }

        rememberFingerprint(fingerprint)
        lastCountedAtMs = now

        val updated = store.increment(candidate, 1)
        overlayManager.show(updated, candidate, animateIncrement = true)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::overlayManager.isInitialized) {
            overlayManager.onConfigurationChanged()
        }
    }

    override fun onInterrupt() {
        // Nothing sensitive held in memory
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (::overlayManager.isInitialized) overlayManager.hide()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cancelPendingHide()
        if (::overlayManager.isInitialized) overlayManager.hide()
        recentFingerprints.clear()
        instance = null
        super.onDestroy()
    }

    fun resetOverlayPosition() {
        if (::overlayManager.isInitialized) {
            overlayManager.resetToDefaultPosition()
        }
    }

    fun refreshOverlayState() {
        if (!::overlayManager.isInitialized) return
        if (!overlayManager.canDrawOverlays()) {
            overlayManager.hide()
            return
        }
        if (activePlatform != null || !store.isAutoHideEnabled()) {
            overlayManager.show(store.getTodayCount(), activePlatform, animateIncrement = false)
        }
    }

    private fun scheduleHide() {
        if (pendingHideRunnable != null) return
        val runnable = Runnable {
            pendingHideRunnable = null
            activePlatform = null
            overlayManager.hide()
        }
        pendingHideRunnable = runnable
        handler.postDelayed(runnable, HIDE_GRACE_PERIOD_MS)
    }

    private fun cancelPendingHide() {
        pendingHideRunnable?.let { handler.removeCallbacks(it) }
        pendingHideRunnable = null
    }

    private fun rememberFingerprint(hash: String) {
        recentFingerprints.addLast(hash)
        while (recentFingerprints.size > MAX_RECENT_HASHES) {
            recentFingerprints.removeFirst()
        }
    }

    /**
     * Traverses visible accessibility nodes (bounded depth/count) strictly in memory.
     * Raw strings are concatenated only to compute a transient SHA-256 digest.
     */
    private fun inspectNodeTree(root: AccessibilityNodeInfo, platform: Platform): ScreenSnapshot {
        var visited = 0
        var hasStrongViewId = false
        var actionMarkerCount = 0
        var hasTitleMarker = false
        val digest = MessageDigest.getInstance("SHA-256")
        var digestBytesFed = 0

        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)

        while (stack.isNotEmpty() && visited < MAX_NODES_SCANNED) {
            val node = stack.removeLast()
            visited++

            val id = node.viewIdResourceName?.lowercase()
            if (id != null) {
                if (platform == Platform.SHORTS &&
                    (id.contains("reel_recycler") ||
                        id.contains("reel_player") ||
                        id.contains("reel_watch") ||
                        id.contains("shorts_container") ||
                        id.contains("reel_dyn_"))
                ) {
                    hasStrongViewId = true
                }
                if (platform == Platform.REELS &&
                    (id.contains("clips_viewer") ||
                        id.contains("clips_video") ||
                        id.contains("reels_viewer") ||
                        id.contains("clips_swipe"))) {
                    hasStrongViewId = true
                }
            }

            val label = buildNodeLabel(node)
            if (label != null) {
                val lower = label.lowercase()
                if (platform == Platform.SHORTS) {
                    if (lower == "shorts" || lower.contains("subscribe")) hasTitleMarker = true
                    if (lower.contains("like") ||
                        lower.contains("dislike") ||
                        lower.contains("comment") ||
                        lower.contains("share") ||
                        lower.contains("remix")) {
                        actionMarkerCount++
                    }
                } else {
                    if (lower == "reels" || lower.contains("original audio")) hasTitleMarker = true
                    if (lower.contains("like") ||
                        lower.contains("comment") ||
                        lower.contains("send") ||
                        lower.contains("share") ||
                        lower.contains("follow")) {
                        actionMarkerCount++
                    }
                }

                // Skip noisy live counters (pure numbers/timestamps) so fingerprint stays stable
                if (digestBytesFed < 640 && label.length in 3..90 && !NUMERIC_OR_TIME_REGEX.matches(label)) {
                    digest.update(label.toByteArray(Charsets.UTF_8))
                    digest.update(0.toByte())
                    digestBytesFed += label.length
                }
            }

            val childCount = node.childCount
            for (i in 0 until childCount) {
                node.getChild(i)?.let { stack.add(it) }
            }
        }

        val isShortVideoScreen = hasStrongViewId || (hasTitleMarker && actionMarkerCount >= 2)
        val fingerprint = if (isShortVideoScreen && digestBytesFed > 0) {
            digest.digest().take(8).joinToString("") { "%02x".format(it) }
        } else {
            null
        }
        return ScreenSnapshot(isShortVideoScreen, fingerprint)
    }

    private fun buildNodeLabel(node: AccessibilityNodeInfo): String? {
        val text = node.text?.toString()?.trim()
        if (!text.isNullOrEmpty()) return text
        val desc = node.contentDescription?.toString()?.trim()
        if (!desc.isNullOrEmpty()) return desc
        return null
    }

    private data class ScreenSnapshot(
        val isShortVideoScreen: Boolean,
        val fingerprint: String?
    ) {
        fun isSameAsLast(last: String?): Boolean = fingerprint != null && fingerprint == last
    }

    companion object {
        const val YOUTUBE_PACKAGE = "com.google.android.youtube"
        const val INSTAGRAM_PACKAGE = "com.instagram.android"
        private const val MAX_NODES_SCANNED = 140
        private const val MAX_RECENT_HASHES = 8
        private const val CONTENT_THROTTLE_MS = 180L
        private const val HIDE_GRACE_PERIOD_MS = 900L
        private val NUMERIC_OR_TIME_REGEX = Regex("^[0-9.,:\skKmMbB%]+$")

        @Volatile
        var instance: ReelMeterService? = null
            private set
    }
}
