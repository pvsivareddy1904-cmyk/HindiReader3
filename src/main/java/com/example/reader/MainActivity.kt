package com.example.reader

import android.app.Activity
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.inputmethod.EditorInfo
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import com.google.mlkit.nl.translate.*
import org.json.JSONArray
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var hindi: TextView
    private lateinit var tts: TextToSpeech
    private val translator = Translation.getClient(
        TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.HINDI).build())
    private var parts = listOf<String>()
    private var index = 0
    private var run = 0          // changes on stop, so old callbacks are ignored
    private var pageUrl = ""
    private var speed = 1.0f
    private var ttsReady = false
    private var playAfterLoad = false
    private val prefs by lazy { getSharedPreferences("places", MODE_PRIVATE) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true }
        val address = EditText(this).apply {
            hint = "Paste a page address"; setSingleLine(); imeOptions = EditorInfo.IME_ACTION_GO
        }
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(v: WebView, url: String, icon: android.graphics.Bitmap?) {
                    stop(); parts = emptyList(); address.setText(url)
                }
                override fun onPageFinished(v: WebView, url: String) {
                    if (playAfterLoad) { playAfterLoad = false; v.postDelayed({ play() }, 1500) }
                }
            }
        }
        address.setOnEditorActionListener { _, _, _ ->
            var u = address.text.toString().trim()
            if (!u.startsWith("http")) u = "https://$u"
            web.loadUrl(u); true
        }
        hindi = TextView(this).apply { textSize = 18f; setPadding(24, 16, 24, 16) }
        val bar = LinearLayout(this)
        fun button(label: String, action: (Button) -> Unit) = Button(this).also { b ->
            b.text = label; b.setOnClickListener { action(b) }
            bar.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        button("Play") { play() }
        button("Pause") { stop() }
        button("Restart") { stop(); index = 0; play() }
        button("Next ch.") { nextChapter() }
        button("1.0x") { b ->
            speed = if (speed >= 1.5f) 0.75f else speed + 0.25f
            b.text = "${speed}x"; tts.setSpeechRate(speed)
        }
        root.addView(address)
        root.addView(web, LinearLayout.LayoutParams(-1, 0, 2f))
        root.addView(ScrollView(this).apply { addView(hindi) }, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(bar)
        setContentView(root)

        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS &&
                tts.setLanguage(Locale("hi", "IN")) >= TextToSpeech.LANG_AVAILABLE
            if (!ttsReady) hindi.text = "Install a Hindi voice in your phone's text-to-speech settings, then reopen the app."
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {}
            @Deprecated("Deprecated in Java") override fun onError(id: String) {}
            override fun onDone(id: String) = runOnUiThread {
                if (id == "$run") { index++; prefs.edit().putInt(pageUrl, index).apply(); speakCurrent() }
            }
        })
    }

    private fun play() {
        if (!ttsReady) { toast("Hindi voice is not ready"); return }
        stop()
        if (parts.isNotEmpty()) { speakCurrent(); return }
        val js = """(function(){
          var best=[],score=0;
          document.querySelectorAll('article,main,section,div').forEach(function(e){
            var p=Array.from(e.children).filter(function(c){return c.tagName==='P'}).map(function(c){return c.innerText.trim()}).filter(Boolean);
            var s=p.join('').length; if(s>score){score=s;best=p}
          });
          return best;
        })()"""
        val wanted = run
        web.evaluateJavascript(js) { result ->
            if (wanted != run) return@evaluateJavascript
            val a = try { JSONArray(result) } catch (e: Exception) { JSONArray() }
            parts = (0 until a.length()).flatMap { a.getString(it).chunked(1000) }
            if (parts.isEmpty()) { toast("No story text found on this page"); return@evaluateJavascript }
            pageUrl = web.url ?: ""
            index = prefs.getInt(pageUrl, 0).let { if (it < parts.size) it else 0 }
            speakCurrent()
        }
    }

    private fun speakCurrent() {
        if (index >= parts.size) { hindi.text = "Chapter finished. Tap Next ch."; return }
        val mine = run
        hindi.text = "Translating… (first use downloads the Hindi model)"
        translator.downloadModelIfNeeded()
            .onSuccessTask { translator.translate(parts[index]) }
            .addOnSuccessListener { text ->
                if (mine != run) return@addOnSuccessListener
                hindi.text = text
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "$mine")
            }
            .addOnFailureListener { if (mine == run) hindi.text = "Translation failed: ${it.message}" }
    }

    private fun stop() { run++; if (::tts.isInitialized) tts.stop() }

    private fun nextChapter() {
        val js = """(function(){
          var a=document.querySelector('a[rel=next]')||Array.from(document.querySelectorAll('a[href]')).find(function(x){return /^\W*next(\s+chapter)?\W*$/i.test(x.innerText)});
          if(a){a.click();return true} return false;
        })()"""
        stop()
        playAfterLoad = true
        web.evaluateJavascript(js) { if (it != "true") { playAfterLoad = false; toast("No next link found") } }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onDestroy() { stop(); tts.shutdown(); translator.close(); web.destroy(); super.onDestroy() }
}
