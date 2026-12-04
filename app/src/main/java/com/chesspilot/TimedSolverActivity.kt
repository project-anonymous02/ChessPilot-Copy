package com.chesspilot

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.chesspilot.engine.TimedChessSolver
import com.chesspilot.automation.human.HumanEloProfile
import com.chesspilot.engine.TimedSolverUpdate
import java.util.Locale

/** Adaptive local simulation and analysis UI. */
class TimedSolverActivity : ComponentActivity() {
    private lateinit var solver: TimedChessSolver
    private lateinit var boardView: ChessBoardView
    private lateinit var fenInput: EditText
    private lateinit var minutesInput: EditText
    private lateinit var timerText: TextView
    private lateinit var statusText: TextView
    private lateinit var movesText: TextView
    private lateinit var pauseButton: Button
    private lateinit var profileSpinner: android.widget.Spinner
    private lateinit var intelligenceText: TextView
    private lateinit var playbackText: TextView
    private var selectedProfile = HumanEloProfile.STOCKFISH
    private var reviewLaunched = false

    private val handler = Handler(Looper.getMainLooper())
    private val timerTick = object : Runnable {
        override fun run() {
            if (!isFinishing && !isDestroyed) {
                timerText.text = "SISA WAKTU  " + formatTime(solver.remainingTimeMs())
                val playback = solver.playbackState()
                playbackText.text = if (playback.activeEventId != null) {
                    "LOCAL EVENT PLAYBACK  ${formatTime(playback.remainingMs)} remaining"
                } else "LOCAL EVENT PLAYBACK  idle"
                handler.postDelayed(this, 250L)
            }
        }
    }

    private val initialFen =
        "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        solver = TimedChessSolver(this) { update ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed) renderUpdate(update)
            }
        }
        buildUi()
        handler.post(timerTick)
    }

    private fun buildUi() {
        val scroll = ScrollView(this).apply {
            setFillViewport(true)
            setBackgroundColor(0xFF10151D.toInt())
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(24))
        }

        root.addView(label("♞  Auto Move 3.0 • Local Lab", 25f, 0xFFFFFFFF.toInt(), true))
        root.addView(label(
            "Simulasi lokal Stockfish dan profil latihan. Tidak ada langkah yang dikirim ke situs pihak ketiga.",
            12f, 0xFF9CA3AF.toInt()
        ).apply { setPadding(0, dp(5), 0, dp(14)) })

        timerText = label("SISA WAKTU  10:00", 22f, 0xFF7CE0A3.toInt(), true)
        timerText.gravity = Gravity.CENTER
        timerText.setPadding(dp(12), dp(14), dp(12), dp(14))
        timerText.setBackgroundColor(0xFF1B2A25.toInt())
        root.addView(timerText)

        boardView = ChessBoardView(this).apply { setPosition(initialFen) }
        root.addView(boardView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(340)
        ).apply { topMargin = dp(14); bottomMargin = dp(12) })

        root.addView(label("Anggaran waktu (menit)", 13f, 0xFFE5E7EB.toInt(), true))
        minutesInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            setText("10")
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF8792A2.toInt())
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(0xFF202A36.toInt())
        }
        root.addView(minutesInput, matchWrap().apply { topMargin = dp(6) })

        root.addView(label("Profil simulasi lokal", 13f, 0xFFE5E7EB.toInt(), true).apply {
            setPadding(0, dp(12), 0, 0)
        })
        profileSpinner = android.widget.Spinner(this).apply {
            adapter = ArrayAdapter(this@TimedSolverActivity, android.R.layout.simple_spinner_dropdown_item,
                HumanEloProfile.values().map { it.label })
            setSelection(HumanEloProfile.values().indexOf(selectedProfile), false)
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                    selectedProfile = HumanEloProfile.values().getOrNull(position) ?: HumanEloProfile.STOCKFISH
                }
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            }
        }
        root.addView(profileSpinner, matchWrap().apply { topMargin = dp(5) })

        root.addView(label("FEN posisi awal", 13f, 0xFFE5E7EB.toInt(), true)
            .apply { setPadding(0, dp(12), 0, 0) })
        fenInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(false)
            minLines = 2
            maxLines = 3
            setText(initialFen)
            textSize = 12f
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF8792A2.toInt())
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setBackgroundColor(0xFF202A36.toInt())
        }
        root.addView(fenInput, matchWrap().apply { topMargin = dp(6) })

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        controls.addView(Button(this).apply {
            text = "Mulai"
            setOnClickListener { startSolver() }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        pauseButton = Button(this).apply {
            text = "Jeda"
            isEnabled = false
            setOnClickListener {
                if (solver.isPaused) {
                    solver.resume()
                    text = "Jeda"
                } else {
                    solver.pause()
                    text = "Lanjut"
                }
            }
        }
        controls.addView(pauseButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            leftMargin = dp(6)
        })
        controls.addView(Button(this).apply {
            text = "Stop"
            setOnClickListener {
                solver.stop()
                pauseButton.isEnabled = false
                statusText.text = "Sesi dihentikan pengguna."
            }
        }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { leftMargin = dp(6) })
        root.addView(controls, matchWrap().apply { topMargin = dp(10) })
        root.addView(Button(this).apply {
            text = "Review Game"
            setOnClickListener {
                reviewLaunched = true
                solver.pause()
                startActivity(Intent(this@TimedSolverActivity, ReviewGameActivity::class.java))
            }
        }, matchWrap().apply { topMargin = dp(6) })

        statusText = label("Siap. Masukkan anggaran waktu lalu mulai.", 13f, 0xFFB8C3D1.toInt())
        statusText.setPadding(0, dp(12), 0, dp(5))
        root.addView(statusText)
        movesText = label("Belum ada langkah.", 12f, 0xFF9CA3AF.toInt())
        movesText.setPadding(0, dp(4), 0, dp(10))
        root.addView(movesText)
        intelligenceText = label("Intelligence belum berjalan.", 11f, 0xFF9CA3AF.toInt()).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setBackgroundColor(0xFF202A36.toInt())
        }
        root.addView(intelligenceText, matchWrap().apply { topMargin = dp(6) })
        playbackText = label("LOCAL EVENT PLAYBACK  idle", 11f, 0xFF7CE0A3.toInt()).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        root.addView(playbackText, matchWrap())

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun startSolver() {
        val minutes = minutesInput.text.toString().trim().toLongOrNull()
        if (minutes == null || minutes !in 1L..60L) {
            statusText.text = "Masukkan waktu antara 1 sampai 60 menit."
            return
        }
        boardView.setPosition(fenInput.text.toString().trim())
        movesText.text = "Menyiapkan sesi…"
        pauseButton.isEnabled = true
        pauseButton.text = "Jeda"
        solver.start(fenInput.text.toString().trim(), minutes * 60_000L, selectedProfile)
    }

    private fun renderUpdate(update: TimedSolverUpdate) {
        boardView.setPosition(update.fen)
        timerText.text = "SISA WAKTU  " + formatTime(update.remainingTimeMs)
        statusText.text = update.detail
        if (update.lastMoveUci != null) {
            movesText.text = "Total langkah: " + update.completedPlies + " • Terakhir: " + update.lastMoveUci
        } else if (update.completedPlies == 0) {
            movesText.text = "Belum ada langkah."
        }
        val state = update.intelligence
        intelligenceText.text = buildString {
            append("PROFILE  ${update.profile.label}\n")
            append("SEARCH BUDGET  ${formatTime(update.consumedSearchMs)} / ${formatTime(update.totalSearchBudgetMs)}\n")
            append("NEXT ALLOCATION  ${formatTime(update.allocationMs)}\n")
            append("PHASE  ${state?.phase?.phase?.label ?: "—"}  •  confidence ${state?.phase?.confidence?.let { String.format(Locale.US, "%.0f%%", it * 100) } ?: "—"}\n")
            append("PHASE HISTORY  ${state?.phaseHistory?.size ?: 0} transitions retained\n")
            append("COMPLEXITY  ${state?.complexity?.category ?: "—"}  •  score ${state?.complexity?.score ?: "—"}\n")
            append("MATE  ${state?.mate?.status ?: "—"}  •  ${state?.mate?.distance?.let { "mate $it" } ?: "no distance"}\n")
            append("MOVE QUALITY  ${state?.moveQuality?.quality ?: "—"}\n")
            val events = state?.events.orEmpty().takeLast(4)
            append("EVENTS  ${if (events.isEmpty()) "None" else events.joinToString { it.type.name + " [" + it.status.name + "]" }}\n")
            update.playback?.takeIf { it.activeEventId != null }?.let {
                append("LOCAL EVENT PLAYBACK  ${formatTime(it.remainingMs)} remaining")
            }
            state?.benchmark?.let { benchmark ->
                append("\nBENCHMARK  ${benchmark.phases.values.sumOf { it.samples }} samples • calibrated: ${benchmark.calibrated}")
            }
        }
        if (update.finished) pauseButton.isEnabled = false
    }

    private fun formatTime(ms: Long): String {
        val seconds = (ms.coerceAtLeast(0L) + 999L) / 1000L
        return String.format(Locale.US, "%02d:%02d", seconds / 60L, seconds % 60L)
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
        }

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onResume() {
        super.onResume()
        if (reviewLaunched) {
            reviewLaunched = false
            solver.resume()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(timerTick)
        if (::solver.isInitialized) solver.close()
        super.onDestroy()
    }
}
