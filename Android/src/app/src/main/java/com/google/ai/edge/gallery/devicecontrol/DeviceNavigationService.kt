package com.google.ai.edge.gallery.devicecontrol

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** User-visible, app-scoped local control. No capture, remote server or background monitoring. */
class DeviceNavigationService : AccessibilityService() {
  companion object {
    @Volatile var active: DeviceNavigationService? = null
      private set
    // Deliberately limited to ordinary non-credential apps.
    val supportedApps = setOf("com.google.android.calculator", "com.android.calculator2",
      "com.google.android.deskclock", "com.android.deskclock", "com.google.android.apps.maps",
      "com.google.android.youtube")
  }
  private var approval: CompletableDeferred<Boolean>? = null
  private var approvalView: LinearLayout? = null
  private val wm get() = getSystemService(WINDOW_SERVICE) as WindowManager

  override fun onServiceConnected() { super.onServiceConnected(); active = this }
  override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
  override fun onInterrupt() { approval?.complete(false) }
  override fun onDestroy() {
    approval?.complete(false)
    approvalView?.let { runCatching { wm.removeView(it) } }
    approvalView = null
    if (active === this) active = null
    super.onDestroy()
  }
  private fun unlocked() = !(getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
  private fun rootFor(pkg: String): AccessibilityNodeInfo? {
    if (!unlocked() || pkg !in supportedApps) return null
    val root = rootInActiveWindow ?: return null
    return root.takeIf { it.packageName?.toString() == pkg }
  }
  fun navigate(action: String): Boolean {
    if (!unlocked()) return false
    return when (action) {
      "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
      "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
      "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
      else -> false
    }
  }

  private suspend fun confirm(prompt: String): Boolean = withContext(Dispatchers.Main) {
    if (approval != null || !unlocked()) return@withContext false
    val answer = CompletableDeferred<Boolean>()
    approval = answer
    val panel = LinearLayout(this@DeviceNavigationService).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(24, 20, 24, 20)
      setBackgroundColor(0xff202124.toInt())
      addView(TextView(context).apply {
        text = "Edge Agent • Autorisation\n" + prompt
        setTextColor(0xffffffff.toInt())
        textSize = 16f
      })
      addView(Button(context).apply { text = "Autoriser une fois"; setOnClickListener { answer.complete(true) } })
      addView(Button(context).apply { text = "Refuser"; setOnClickListener { answer.complete(false) } })
    }
    val params = WindowManager.LayoutParams(
      WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
      WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP }
    try {
      wm.addView(panel, params)
      approvalView = panel
      withTimeoutOrNull(30_000L) { answer.await() } == true
    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
      catch (_: Exception) { false }
    finally {
      runCatching { wm.removeView(panel) }
      approvalView = null
      approval = null
    }
  }

  private fun nodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
    val result = mutableListOf<AccessibilityNodeInfo>()
    val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    while (queue.isNotEmpty() && result.size < 180) {
      val node = queue.removeFirst()
      result.add(node)
      if (!node.isPassword) for (i in 0 until node.childCount.coerceAtMost(60)) {
        node.getChild(i)?.let { queue.add(it) }
      }
    }
    return result
  }
  private fun label(n: AccessibilityNodeInfo) = n.text?.toString()?.take(160)?.takeIf { it.isNotBlank() }
    ?: n.contentDescription?.toString()?.take(160).orEmpty()

  suspend fun interact(pkg: String, action: String, value: String): Map<String, String> = withContext(Dispatchers.Main) {
    fun error(s: String) = mapOf("error" to s)
    if (rootFor(pkg) == null) return@withContext error("Open a supported app first; locked or different screen")
    if (action !in setOf("read_screen", "click", "type", "scroll_down", "scroll_up")) return@withContext error("Unsupported screen action")
    if (value.length > 500) return@withContext error("Input too long")
    val description = "$pkg\n$action" + if (value.isNotEmpty()) "\n$value" else ""
    if (!confirm(description)) return@withContext error("Not approved")
    // The overlay was removed; never act on an unrelated window.
    val root = rootFor(pkg) ?: return@withContext error("Screen changed")
    val visible = nodes(root).filter { it.isVisibleToUser && !it.isPassword && it.packageName?.toString() == pkg }
    when (action) {
      "read_screen" -> mapOf("screen" to visible.map { label(it) }.filter { it.isNotBlank() }.distinct().take(50).joinToString("\n").take(3500))
      "click" -> {
        if (value.isBlank()) return@withContext error("Provide an exact visible label")
        val matching = visible.filter { label(it).equals(value, ignoreCase = true) }
        if (matching.size != 1) return@withContext error("Label not unique or missing")
        var node: AccessibilityNodeInfo? = matching.single()
        var performed = false
        repeat(5) {
          val current = node
          if (!performed && current != null && !current.isPassword && current.packageName?.toString() == pkg) {
            if (current.isClickable && current.isEnabled) performed = current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            node = current.parent
          }
        }
        if (performed) mapOf("result" to "Click requested") else error("Not clickable")
      }
      "type" -> {
        val fields = visible.filter { it.isEditable && it.isFocused && it.isEnabled }
        if (fields.size != 1) return@withContext error("Focus one editable non-password field")
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        if (fields.single().performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) mapOf("result" to "Text entered") else error("Text rejected")
      }
      else -> {
        val scroll = visible.firstOrNull { it.isScrollable && it.isEnabled } ?: return@withContext error("No scrollable area")
        val direction = if (action == "scroll_down") AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (scroll.performAction(direction)) mapOf("result" to "Scroll requested") else error("Scroll rejected")
      }
    }
  }
}
