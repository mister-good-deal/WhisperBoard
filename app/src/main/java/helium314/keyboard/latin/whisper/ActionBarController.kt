package helium314.keyboard.latin.whisper

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import helium314.keyboard.latin.R

private const val TAG = "ActionBarController"

/** The mic button under the suggestion strip. */
@SuppressLint("ClickableViewAccessibility")
class ActionBarController(
    actionBarView: View,
    private val onMicPress: Runnable,
    private val onMicRelease: Runnable,
) {
    private val micButton: ImageButton = actionBarView.findViewById(R.id.action_bar_toggle)
    private var pulseAnimator: ObjectAnimator? = null

    init {
        // Push-to-talk : enregistre tant que le doigt est sur le bouton.
        // requestDisallowInterceptTouchEvent empeche un parent (ScrollView, etc.)
        // de voler le geste et de declencher un ACTION_CANCEL premature.
        micButton.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    Log.d(TAG, "mic ACTION_DOWN -> press")
                    onMicPress.run()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    Log.d(TAG, "mic ACTION_${if (ev.actionMasked == MotionEvent.ACTION_UP) "UP" else "CANCEL"} -> release")
                    onMicRelease.run()
                    true
                }
                else -> false
            }
        }
    }

    fun updateRecordingState(state: WhisperManager.RecordingState) {
        when (state) {
            WhisperManager.RecordingState.RECORDING -> {
                setMicColor(Color.parseColor("#CC0000"))
                startPulseAnimation()
            }
            WhisperManager.RecordingState.TRANSCRIBING -> {
                stopPulseAnimation()
                setMicColor(Color.parseColor("#FF8800"))
            }
            WhisperManager.RecordingState.IDLE -> {
                stopPulseAnimation()
                setMicColor(Color.TRANSPARENT)
                micButton.alpha = 1f
            }
        }
    }

    private fun setMicColor(color: Int) {
        micButton.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
    }

    private fun startPulseAnimation() {
        stopPulseAnimation()
        pulseAnimator = ObjectAnimator.ofFloat(micButton, "alpha", 1f, 0.4f).apply {
            duration = 600
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun stopPulseAnimation() {
        pulseAnimator?.cancel()
        pulseAnimator = null
    }
}
