package com.personalguardian.accountability.automation

import android.view.accessibility.AccessibilityNodeInfo

/**
 * Best-effort UI automation for the separate, official ChatGPT app: finds a
 * text input on screen, types the prompt into it, then finds something that
 * looks like a send button and taps it.
 *
 * This is the SAME kind of thing screen readers and tools like Tasker's
 * AutoInput do every day — using Android's public Accessibility API to act on
 * the user's own already-installed app on their own behalf. It is NOT reading
 * or reacting to anyone else's data: it only runs when the user explicitly
 * asks Guardian to "ask ChatGPT" something, and only in the ChatGPT app.
 *
 * It is explicitly fragile BY NATURE, not by poor implementation: it has no
 * knowledge of ChatGPT's real view IDs (those aren't public), so it guesses
 * using generic heuristics (the biggest editable field, a node whose text or
 * description mentions "send"/"message"). Any redesign of the ChatGPT app can
 * break this silently. Callers MUST have a non-automation fallback (copy the
 * prompt to the clipboard) for when it fails — see GuardianAccessibilityService.
 */
class ChatGptAutomator {

    /** Finds the most likely text-entry field and sets its text. Returns true if one was found. */
    fun fillPrompt(root: AccessibilityNodeInfo, prompt: String): Boolean {
        val editable = findBest(root) { node ->
            node.isEditable && node.isVisibleToUser
        } ?: return false

        val arguments = android.os.Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                prompt
            )
        }
        val result = editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
        @Suppress("DEPRECATION") editable.recycle()
        return result
    }

    /** Finds the most likely "send" control and taps it. Returns true if one was found and clicked. */
    fun tapSend(root: AccessibilityNodeInfo): Boolean {
        val sendNode = findBest(root) { node ->
            if (!node.isClickable || !node.isVisibleToUser) return@findBest false
            val desc = node.contentDescription?.toString()?.lowercase() ?: ""
            val text = node.text?.toString()?.lowercase() ?: ""
            desc.contains("send") || text.contains("send") || desc.contains("submit")
        } ?: return false
        val result = sendNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        @Suppress("DEPRECATION") sendNode.recycle()
        return result
    }

    /**
     * Bounded breadth-first search so a deep/odd tree can never hang this.
     * Recycles every node it visits except whichever one currently matches, so
     * a 500-node traversal doesn't exhaust the system's (small, pre-API-33)
     * AccessibilityNodeInfo pool — on API 33+ recycle() is a documented no-op,
     * so this is free there and necessary on this app's own API 26–32 range.
     */
    private fun findBest(
        root: AccessibilityNodeInfo,
        matches: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var best: AccessibilityNodeInfo? = null
        while (queue.isNotEmpty() && visited < 500) {
            val node = queue.removeFirst()
            visited++
            val isMatch = matches(node)
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
            if (isMatch) {
                // Prefer the later match in traversal order (typically closer to
                // the visible input bar in a chat UI) — recycle the previous
                // candidate since it's no longer needed.
                @Suppress("DEPRECATION") best?.recycle()
                best = node
            } else if (node !== root) {
                @Suppress("DEPRECATION") node.recycle()
            }
        }
        return best
    }
}
