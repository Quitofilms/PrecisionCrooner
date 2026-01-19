package com.example.precisioncrooner

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.*
import android.os.Bundle
import android.os.CountDownTimer
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import kotlin.math.*

class MainActivity : AppCompatActivity() {

    private var audioTrack: AudioTrack? = null
    private var audioRecord: AudioRecord? = null
    private var isPlaying = false
    private var isListening = false
    private var currentFrequency = 110.0 // A2 Anchor
    private var countDownTimer: CountDownTimer? = null
    private var dayCount = 0
    private var isReaperEnabled = false

    private lateinit var multiplierValue: TextView
    private lateinit var taskDescription: TextView
    private lateinit var timerText: TextView
    private lateinit var calendarGrid: GridLayout
    private lateinit var statusIndicator: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        supportActionBar?.hide()

        multiplierValue = findViewById(R.id.multiplierValue)
        taskDescription = findViewById(R.id.taskDescription)
        timerText = findViewById(R.id.timerText)
        calendarGrid = findViewById(R.id.calendarGrid)
        statusIndicator = findViewById(R.id.pitchStatusIndicator)
        val versionLabel = findViewById<TextView>(R.id.versionLabel)

        val btnCalibrate = findViewById<Button>(R.id.btnCalibrate)
        val btnDrone = findViewById<Button>(R.id.btnDrone)
        val freqLabel = findViewById<TextView>(R.id.currentFreqLabel)
        val btnLowEnergy = findViewById<Button>(R.id.btnLowEnergy)
        val btnBack = findViewById<Button>(R.id.btnBack)
        val toggleReaper = findViewById<ToggleButton>(R.id.toggleReaper)

        try {
            val pInfo = packageManager.getPackageInfo(packageName, 0)
            versionLabel.text = "v${pInfo.versionName}"
        } catch (e: Exception) { versionLabel.text = "v1.1" }

        val sharedPref = getPreferences(Context.MODE_PRIVATE)
        dayCount = sharedPref.getInt("DAY_COUNT", 0)

        updateDisplay()

        btnBack.setOnClickListener {
            if (dayCount > 0) {
                dayCount--
                saveAndRefresh()
            }
        }

        toggleReaper.setOnCheckedChangeListener { _, isChecked ->
            isReaperEnabled = isChecked
        }

        freqLabel.setOnClickListener {
            currentFrequency = if (currentFrequency == 110.0) 130.81 else 110.0
            freqLabel.text = if (currentFrequency == 110.0) "Anchor: A2 (110Hz)" else "Anchor: C3 (130Hz)"
            if (isPlaying) { stopDrone(); startDrone(currentFrequency) }
        }

        btnDrone.setOnClickListener {
            if (isPlaying) {
                stopAllVocalTech()
            } else {
                startDrone(currentFrequency)
                startListening()
                btnDrone.text = "STOP"
                timerText.visibility = View.VISIBLE
                countDownTimer = object : CountDownTimer(30000, 1000) {
                    override fun onTick(m: Long) { timerText.text = "00:${m / 1000}" }
                    override fun onFinish() {
                        stopAllVocalTech()
                        incrementAndSave()
                    }
                }.start()
            }
            isPlaying = !isPlaying
        }

        btnCalibrate.setOnClickListener { stopAllVocalTech(); incrementAndSave() }
        btnLowEnergy.setOnClickListener { incrementAndSave() }
    }

    private fun incrementAndSave() {
        val sharedPref = getPreferences(Context.MODE_PRIVATE)
        dayCount++
        if (dayCount > sharedPref.getInt("MAX_DAY_REACHED", 0)) {
            sharedPref.edit().putInt("MAX_DAY_REACHED", dayCount).apply()
        }
        saveAndRefresh()
    }

    private fun saveAndRefresh() {
        getPreferences(Context.MODE_PRIVATE).edit().putInt("DAY_COUNT", dayCount).apply()
        updateDisplay()
    }

    private fun updateDisplay() {
        multiplierValue.text = String.format("%.2fx", 1.01.pow(dayCount.toDouble()))
        taskDescription.text = when {
            dayCount < 7 -> "Phase 1: 30s A2 Anchor Hum"
            dayCount < 14 -> "Phase 2: A2 to B2 Interval Jump"
            else -> "Phase 3: The Anchor Slide"
        }
        updateGrid()
    }

    private fun updateGrid() {
        val max = getPreferences(Context.MODE_PRIVATE).getInt("MAX_DAY_REACHED", 0)
        calendarGrid.removeAllViews()
        for (i in 1..365) {
            val s = View(this)
            val p = GridLayout.LayoutParams()
            p.width = 46; p.height = 46; p.setMargins(4, 4, 4, 4)
            s.layoutParams = p
            s.setBackgroundColor(if (i <= dayCount) Color.parseColor("#03DAC5") else Color.parseColor("#222222"))
            s.setOnClickListener { if (i <= max) { dayCount = i; saveAndRefresh() } }
            calendarGrid.addView(s)
        }
    }

    private fun startListening() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        isListening = true
        val sr = 44100
        val bs = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        audioRecord = AudioRecord(MediaRecorder.AudioSource.MIC, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bs)
        audioRecord?.startRecording()

        Thread {
            val buf = ShortArray(bs)
            while (isListening) {
                val r = audioRecord?.read(buf, 0, bs) ?: 0
                if (r > 0) {
                    val freq = calcFreq(buf, sr)
                    val amp = buf.map { abs(it.toInt()) }.average() // Vocal Weight detection

                    runOnUiThread {
                        val isLocked = freq > (currentFrequency - 3) && freq < (currentFrequency + 3)
                        statusIndicator.text = when {
                            isLocked -> "LOCKED"
                            freq < (currentFrequency - 3) && freq > 40 -> "↑ HIGHER"
                            freq > (currentFrequency + 3) -> "↓ LOWER"
                            else -> "OFF"
                        }

                        // Vocal Weight Heatmap
                        val alpha = (amp / 3000.0 * 255).coerceIn(50.0, 255.0).toInt()
                        if (isLocked) {
                            statusIndicator.setBackgroundColor(Color.argb(alpha, 3, 218, 197))
                        } else {
                            statusIndicator.setBackgroundColor(Color.argb(alpha, 51, 51, 51))
                        }
                    }
                }
            }
        }.start()
    }

    private fun calcFreq(b: ShortArray, sr: Int): Double {
        var zc = 0
        for (i in 1 until b.size) if ((b[i-1] >= 0 && b[i] < 0) || (b[i-1] < 0 && b[i] >= 0)) zc++
        return (zc.toDouble() * sr / (2.0 * b.size))
    }

    private fun startDrone(f: Double) {
        val sr = 44100
        val b = ShortArray(sr)
        for (i in 0 until sr) b[i] = (sin(2.0 * PI * i / (sr / f)) * Short.MAX_VALUE).toInt().toShort()
        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(b.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build()
        audioTrack?.write(b, 0, b.size); audioTrack?.setLoopPoints(0, b.size, -1); audioTrack?.play()
    }

    private fun stopAllVocalTech() {
        isListening = false; audioRecord?.stop(); audioRecord?.release(); audioRecord = null
        audioTrack?.stop(); audioTrack?.release(); audioTrack = null
        countDownTimer?.cancel(); timerText.visibility = View.INVISIBLE
        statusIndicator.text = "OFF"; statusIndicator.setBackgroundColor(Color.parseColor("#333333"))
        isPlaying = false
    }

    private fun stopDrone() { audioTrack?.stop(); audioTrack?.release(); audioTrack = null }
    override fun onPause() { super.onPause(); stopAllVocalTech() }
}