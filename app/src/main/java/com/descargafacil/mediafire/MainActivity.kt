package com.descargafacil.mediafire

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.text.InputType
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class MainActivity : Activity() {
    private lateinit var input: EditText
    private lateinit var btn: Button
    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView
    private val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
    private var enqueued = 0
    private var failed = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        input = EditText(this).apply {
            hint = "Link de la carpeta de MediaFire"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }
        btn = Button(this).apply { text = "Descargar carpeta completa" }
        logView = TextView(this).apply { textSize = 13f }
        scroll = ScrollView(this).apply { addView(logView) }
        root.addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(btn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(root)

        if (intent?.action == Intent.ACTION_SEND) {
            input.setText(intent.getStringExtra(Intent.EXTRA_TEXT) ?: "")
        }
        btn.setOnClickListener { start() }
    }

    private fun log(s: String) = runOnUiThread {
        logView.append(s + "\n")
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun start() {
        val m = Regex("""mediafire\.com/(?:folder/|\?)([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)
            .find(input.text.toString())
        if (m == null) { Toast.makeText(this, "Link de carpeta no válido", Toast.LENGTH_SHORT).show(); return }
        val key = m.groupValues[1]
        btn.isEnabled = false
        enqueued = 0; failed = 0
        logView.text = ""
        Thread {
            try {
                val name = folderName(key)
                log("Carpeta: $name")
                walk(key, clean(name))
                log("\nListo: $enqueued archivos enviados a descargas, $failed fallidos.")
                log("Los verás en Descargas/MediaFire/${clean(name)}")
            } catch (e: Exception) {
                log("Error: ${e.message}")
            }
            runOnUiThread { btn.isEnabled = true }
        }.start()
    }

    private fun clean(s: String) = s.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().ifEmpty { "carpeta" }

    private fun get(u: String): String {
        val c = URL(u).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", UA)
        c.connectTimeout = 20000; c.readTimeout = 30000
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    private fun api(path: String, key: String, extra: String = ""): JSONObject =
        JSONObject(get("https://www.mediafire.com/api/1.5/$path?folder_key=${URLEncoder.encode(key, "UTF-8")}$extra&response_format=json"))
            .getJSONObject("response")

    private fun folderName(key: String) =
        api("folder/get_info.php", key).getJSONObject("folder_info").optString("name", "MediaFire")

    private fun walk(key: String, path: String) {
        var chunk = 1
        while (true) {
            val fc = api("folder/get_content.php", key, "&content_type=files&chunk=$chunk&chunk_size=100").getJSONObject("folder_content")
            val files = fc.optJSONArray("files")
            if (files != null) for (i in 0 until files.length()) {
                val f = files.getJSONObject(i)
                val fname = f.getString("filename")
                try {
                    val page = f.getJSONObject("links").getString("normal_download")
                    val direct = directLink(page)
                    enqueue(direct, path, fname)
                    enqueued++
                    log("✓ $path/$fname")
                } catch (e: Exception) {
                    failed++
                    log("✗ $path/$fname (${e.message})")
                }
            }
            if (fc.optString("more_chunks") != "yes") break
            chunk++
        }
        chunk = 1
        while (true) {
            val fc = api("folder/get_content.php", key, "&content_type=folders&chunk=$chunk&chunk_size=100").getJSONObject("folder_content")
            val folders = fc.optJSONArray("folders")
            if (folders != null) for (i in 0 until folders.length()) {
                val fo = folders.getJSONObject(i)
                walk(fo.getString("folderkey"), path + "/" + clean(fo.getString("name")))
            }
            if (fc.optString("more_chunks") != "yes") break
            chunk++
        }
    }

    private fun directLink(page: String): String {
        val html = get(page)
        val m = Regex("""https?://download[0-9]*\.mediafire\.com/[^"'\s<>]+""").find(html)
            ?: throw Exception("sin link directo")
        return m.value.replace("&amp;", "&")
    }

    private fun enqueue(url: String, path: String, name: String) {
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val r = DownloadManager.Request(Uri.parse(url))
            .setTitle(name)
            .addRequestHeader("User-Agent", UA)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "MediaFire/$path/${clean(name)}")
        dm.enqueue(r)
    }
}
