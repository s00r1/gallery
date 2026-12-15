package com.google.ai.edge.gallery.devicecontrol

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/** User-operated Storage Access Framework import/export for the private text workspace. */
class WorkspaceActivity : Activity() {
  private val workspace get() = File(filesDir, "edge-agent-workspace").apply { mkdirs() }
  private val validName = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,80}\\.(txt|md|csv|json|html|py|js)")
  private lateinit var filename: EditText
  private lateinit var listing: TextView
  private val maxBytes = 65536

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 32, 32, 32) }
    panel.addView(TextView(this).apply { text = "Edge Agent • Fichiers texte"; textSize = 22f })
    listing = TextView(this)
    panel.addView(listing)
    filename = EditText(this).apply { hint = "exemple.txt"; setSingleLine(true); setText(savedInstanceState?.getString("name") ?: "notes.txt") }
    panel.addView(filename)
    fun button(label: String, onClick: () -> Unit) {
      panel.addView(Button(this).apply { text = label; setOnClickListener { onClick() } })
    }
    button("Importer un fichier (max. 64 Kio)") {
      if (checkedFile() == null) return@button
      if (checkedFile()?.exists() == true) { message("Le nom existe déjà. Choisis un autre nom."); return@button }
      startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE)
      }, 101)
    }
    button("Exporter le fichier sélectionné") {
      val file = checkedFile() ?: return@button
      if (!file.isFile || file.length() > maxBytes) { message("Fichier absent ou trop volumineux"); return@button }
      startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        type = "text/plain"; addCategory(Intent.CATEGORY_OPENABLE); putExtra(Intent.EXTRA_TITLE, file.name)
      }, 102)
    }
    button("Actualiser") { refresh() }
    button("Retour au chat") { finish() }
    setContentView(ScrollView(this).apply { addView(panel) })
    refresh()
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    outState.putString("name", filename.text.toString())
  }

  private fun checkedFile(): File? {
    val name = filename.text.toString()
    if (!validName.matches(name)) { message("Nom simple avec extension texte obligatoire"); return null }
    return File(workspace, name)
  }
  private fun refresh() { listing.text = workspace.listFiles().orEmpty().filter { it.isFile }.map { it.name }.sorted().joinToString("\n").ifBlank { "Aucun fichier" } }
  private fun message(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

  @Deprecated("Activity result API used for compatibility with the native document picker")
  override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
    super.onActivityResult(requestCode, resultCode, data)
    if (resultCode != RESULT_OK || requestCode !in setOf(101, 102)) return
    val uri = data?.data ?: return
    val file = checkedFile() ?: return
    try {
      if (requestCode == 101) {
        if (file.exists()) { message("Ce fichier existe déjà"); return }
        val bytes = contentResolver.openInputStream(uri)?.use { input ->
          val result = java.io.ByteArrayOutputStream()
          val buffer = ByteArray(4096)
          while (true) {
            val size = input.read(buffer)
            if (size < 0) break
            if (result.size() + size > maxBytes) throw IllegalArgumentException("Fichier trop volumineux")
            result.write(buffer, 0, size)
          }
          result.toByteArray()
        } ?: throw IllegalArgumentException("Fichier inaccessible")
        val decoded = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        if (!file.createNewFile()) throw IllegalArgumentException("Fichier déjà présent")
        file.writeText(decoded)
        message("Importé : ${file.name}")
      } else {
        if (!file.isFile || file.length() > maxBytes) throw IllegalArgumentException("Fichier indisponible")
        contentResolver.openOutputStream(uri, "wt")?.use { out -> file.inputStream().use { it.copyTo(out) } }
          ?: throw IllegalArgumentException("Destination inaccessible")
        message("Export terminé")
      }
    } catch (e: Exception) { message(e.message ?: "Erreur de fichier") }
    refresh()
  }
}
