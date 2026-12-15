package com.google.ai.edge.gallery.tools

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import com.google.ai.edge.gallery.devicecontrol.DeviceNavigationService
import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** Local, user-confirmed device actions. No remote endpoint or background automation. */
class DeviceControlTool(private val context: Context) : ToolDefinition {
  override val alwaysAllow = false
  @Volatile override var executionContext: ToolExecutionContext? = null

  @Tool(description = "Open an installed app or Android settings, list launcher apps, or navigate home/back/recents. Each call needs user confirmation.")
  fun deviceControl(
    @ToolParam(description = "One of: list_apps, open_app, settings, wifi, bluetooth, accessibility_settings, home, back, recents") action: String,
    @ToolParam(description = "Exact package name for open_app; empty string for other actions.") packageName: String,
  ): Map<String, String> = runBlocking {
    val allowed = setOf("list_apps", "open_app", "settings", "wifi", "bluetooth", "accessibility_settings", "home", "back", "recents")
    if (action !in allowed) return@runBlocking mapOf("error" to "Unsupported action")
    if (action == "open_app" && !packageName.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))) {
      return@runBlocking mapOf("error" to "Invalid package name")
    }
    val session = executionContext ?: return@runBlocking mapOf("error" to "No active user session")
    val details = if (action == "open_app") packageName else ""
    if (!session.requestActionExecution("Device: $action", details)) {
      return@runBlocking mapOf("error" to "User denied")
    }
    try {
      withContext(Dispatchers.Main) {
        when (action) {
          "list_apps" -> {
            val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = context.packageManager.queryIntentActivities(query, PackageManager.ResolveInfoFlags.of(0))
              .map { "${it.loadLabel(context.packageManager)}: ${it.activityInfo.packageName}" }
              .distinct().sorted().take(200)
            mapOf("apps" to apps.joinToString("\n"))
          }
          "home", "back", "recents" -> {
            val service = DeviceNavigationService.active
            if (service == null) mapOf("error" to "Enable Edge Agent accessibility in Android settings first")
            else if (service.navigate(action)) mapOf("result" to "Navigation requested")
            else mapOf("error" to "Android rejected navigation")
          }
          else -> {
            val intent = when (action) {
              "open_app" -> context.packageManager.getLaunchIntentForPackage(packageName)
              "settings" -> Intent(Settings.ACTION_SETTINGS)
              "wifi" -> Intent(Settings.ACTION_WIFI_SETTINGS)
              "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
              "accessibility_settings" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
              else -> null
            }
            if (intent == null) mapOf("error" to "App not found or unavailable")
            else {
              context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
              mapOf("result" to "Launch requested")
            }
          }
        }
      }
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      mapOf("error" to (e.message ?: "Android action failed"))
    }
  }
}
