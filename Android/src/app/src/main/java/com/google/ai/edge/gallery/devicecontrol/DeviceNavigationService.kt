package com.google.ai.edge.gallery.devicecontrol

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/** Navigation only: never reads screen contents, types text, or runs unsolicited tasks. */
class DeviceNavigationService : AccessibilityService() {
  companion object {
    @Volatile var active: DeviceNavigationService? = null
      private set
  }

  override fun onServiceConnected() {
    super.onServiceConnected()
    active = this
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
  override fun onInterrupt() = Unit

  override fun onDestroy() {
    if (active === this) active = null
    super.onDestroy()
  }

  fun navigate(action: String): Boolean = when (action) {
    "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
    "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
    "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
    else -> false
  }
}
