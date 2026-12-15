package com.google.ai.edge.gallery.tools

import android.content.Context
import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** Bounded private text workspace, never arbitrary Android filesystem access. */
class WorkspaceFileTool(private val context: Context) : ToolDefinition {
  override val alwaysAllow = false
  @Volatile override var executionContext: ToolExecutionContext? = null

  @Tool(description = "List, read, create or replace text files in the private Edge Agent workspace. Confirm each operation. Not shared storage.")
  fun workspaceFile(
    @ToolParam(description = "list, read, create or replace") action: String,
    @ToolParam(description = "Simple filename ending in .txt, .md, .csv, .json, .html, .py or .js; empty for list") name: String,
    @ToolParam(description = "UTF-8 text for create/replace; empty otherwise") content: String,
  ): Map<String, String> = runBlocking(Dispatchers.IO) {
    if (action !in setOf("list", "read", "create", "replace")) return@runBlocking mapOf("error" to "Unknown action")
    if (action != "list" && !name.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,80}\\.(txt|md|csv|json|html|py|js)"))) return@runBlocking mapOf("error" to "Invalid filename")
    if (content.toByteArray(Charsets.UTF_8).size > 65536) return@runBlocking mapOf("error" to "Max 64 KiB")
    val session = executionContext ?: return@runBlocking mapOf("error" to "No active session")
    if (!session.requestActionExecution("Workspace: $action", "$name\n${if (action in setOf("create", "replace")) content else ""}")) return@runBlocking mapOf("error" to "User denied")
    if (action == "read" || action == "list") session.sensitiveDataGuard.markLocalDataInContext()
    try {
      val dir = File(context.filesDir, "edge-agent-workspace")
      if (!dir.exists() && !dir.mkdirs()) return@runBlocking mapOf("error" to "Workspace unavailable")
      val file = File(dir, name)
      when (action) {
        "list" -> mapOf("files" to dir.listFiles().orEmpty().filter { it.isFile }.map { it.name }.sorted().take(200).joinToString("\n"))
        "read" -> if (!file.isFile || file.length() > 65536) mapOf("error" to "Missing or too large") else mapOf("text" to file.readText())
        "create" -> if (!file.createNewFile()) mapOf("error" to "File exists; use replace") else { file.writeText(content); mapOf("result" to "Created $name") }
        else -> if (!file.isFile) mapOf("error" to "Missing; use create") else { file.writeText(content); mapOf("result" to "Replaced $name") }
      }
    } catch (e: Exception) { mapOf("error" to (e.message ?: "File operation failed")) }
  }
}
