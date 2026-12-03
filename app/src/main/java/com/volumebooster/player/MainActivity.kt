package com.volumebooster.player

import android.Manifest
import android.content.ContentUris
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

data class Track(val uri: Uri, val title: String)

class MainActivity : AppCompatActivity() {
    private val ACCENT = Color.parseColor("#e02020")
    private val BG = Color.parseColor("#0d0d0d")
    private val FG = Color.parseColor("#e0e0e0")

    private val engine = AudioEngine()
    private val tracks = mutableListOf<Track>()
    private var current = -1
    private lateinit var nowPlaying: TextView
    private lateinit var playBtn: Button
    private lateinit var listView: ListView

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) loadTracks() else toast("لازم تدي إذن قراءة الملفات الصوتية")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
                   else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
            loadTracks()
        } else {
            permLauncher.launch(perm)
        }
    }

    override fun onDestroy() {
        engine.release()
        super.onDestroy()
    }

    // ---------------- UI ----------------

    private fun buildUi(): ScrollView {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        root.addView(text("Volume Booster Player", 20f, ACCENT).apply { gravity = Gravity.CENTER })

        nowPlaying = text("لم يتم اختيار أغنية", 13f, FG)
        nowPlaying.gravity = Gravity.CENTER
        root.addView(nowPlaying)

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        controls.addView(button("⏮") { playAt(current - 1) })
        playBtn = button("▶") { togglePlay() }
        controls.addView(playBtn)
        controls.addView(button("⏭") { playAt(current + 1) })
        root.addView(controls)

        root.addView(section("مضاعفة الصوت"))
        root.addView(slider("Volume", 0, 400, engine.gainPercent, { "$it%" }) {
            engine.gainPercent = it; engine.applyAll()
        })

        root.addView(section("Equalizer"))
        val bandNames = listOf("32 Hz", "64 Hz", "125 Hz", "250 Hz", "500 Hz",
                               "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz")
        for (i in 0 until 10) {
            root.addView(slider(bandNames[i], -120, 120, engine.eqValues[i],
                { String.format("%+.1f dB", it / 10.0) }) {
                engine.eqValues[i] = it; engine.applyAll()
            })
        }

        root.addView(section("تأثيرات"))
        root.addView(slider("Bass Boost", 0, 12, engine.bassDb, { "$it dB" }) {
            engine.bassDb = it; engine.applyAll()
        })
        root.addView(slider("Treble Boost", 0, 12, engine.trebleDb, { "$it dB" }) {
            engine.trebleDb = it; engine.applyAll()
        })
        root.addView(slider("Reverberation", 0, 100, engine.reverbAmount, { "$it" }) {
            engine.reverbAmount = it; engine.applyAll()
        })

        root.addView(section("الأغاني على الجهاز"))
        listView = ListView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(300))
            setOnItemClickListener { _, _, pos, _ -> playAt(pos) }
        }
        root.addView(listView)

        return ScrollView(this).apply { setBackgroundColor(BG); addView(root) }
    }

    /** One row: label | slider | value readout (updates while dragging). */
    private fun slider(
        label: String, min: Int, max: Int, value: Int,
        fmt: (Int) -> String, onChange: (Int) -> Unit
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        val name = text(label, 13f, FG).apply { width = dp(110) }
        val readout = text(fmt(value), 13f, ACCENT).apply {
            width = dp(90); gravity = Gravity.END
        }
        val bar = SeekBar(this).apply {
            this.max = max - min
            progress = value - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    val v = p + min
                    readout.text = fmt(v)
                    if (fromUser) onChange(v)
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        row.addView(name)
        row.addView(bar, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(readout)
        return row
    }

    private fun section(title: String) = text(title, 15f, ACCENT).apply {
        setPadding(0, dp(14), 0, dp(4))
    }

    private fun text(s: String, size: Float, color: Int) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setBackgroundColor(Color.parseColor("#111111"))
        setTextColor(FG)
        setOnClickListener { onClick() }
    }

    // ---------------- Music ----------------

    private fun loadTracks() {
        tracks.clear()
        contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE),
            "${MediaStore.Audio.Media.IS_MUSIC} != 0", null,
            "${MediaStore.Audio.Media.TITLE} ASC"
        )?.use { c ->
            while (c.moveToNext()) {
                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(0))
                tracks.add(Track(uri, c.getString(1) ?: "Unknown"))
            }
        }
        listView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1,
            tracks.map { it.title })
        if (tracks.isEmpty()) toast("ما فيش ملفات صوت على الجهاز")
    }

    private fun playAt(index: Int) {
        if (tracks.isEmpty()) return
        val i = ((index % tracks.size) + tracks.size) % tracks.size
        current = i
        try {
            engine.load(this, tracks[i].uri) { playAt(current + 1) }
            engine.play()
            nowPlaying.text = tracks[i].title
            playBtn.text = "⏸"
        } catch (e: Exception) {
            toast("تعذر تشغيل الملف")
        }
    }

    private fun togglePlay() {
        if (current < 0) { playAt(0); return }
        if (engine.isPlaying) { engine.pause(); playBtn.text = "▶" }
        else { engine.play(); playBtn.text = "⏸" }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
