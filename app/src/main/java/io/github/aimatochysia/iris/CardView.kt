package io.github.aimatochysia.iris

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/** The message itself. Tap opens it, a swipe puts it away. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class CardView(c: Context, note: Note, kind: Card, dark: Boolean, hideText: Boolean, private val act: (PendingIntent?) -> Unit) : FrameLayout(c) {
    private val body = LinearLayout(c)

    init {
        val ink = if (dark) 0xFFEFECFF.toInt() else 0xFF1C1740.toInt(); val ground = if (dark) 0xFF1B1830.toInt() else 0xFFFFFFFF.toInt(); val pill = kind == Card.PILL
        setPadding(dp(6), dp(4), dp(6), dp(14)); clipToPadding = false
        body.orientation = LinearLayout.VERTICAL; body.background = round(ground, if (pill) 40f else 28f); body.elevation = dp(6).toFloat()
        body.setPadding(dp(if (pill) 8 else 16), dp(if (pill) 8 else 14), dp(if (pill) 20 else 16), dp(if (pill) 8 else 14))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }; body.addView(row)
        row.addView(ImageView(c).apply { setImageBitmap(note.icon); outlineProvider = android.view.ViewOutlineProvider.BACKGROUND; background = round(0, 30f); clipToOutline = true; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }; row.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        fun line(s: String, bold: Boolean, max: Int) = TextView(c).apply { text = s; textSize = 15f; setTextColor(ink); if (bold) typeface = Typeface.DEFAULT_BOLD; maxLines = max; ellipsize = TextUtils.TruncateAt.END; col.addView(this) }
        line(if (hideText) note.app else note.title, true, 1)
        val text = if (hideText) "New message" else note.text; if (text.isNotBlank()) line(text, false, if (pill) 1 else 3)
        if (!pill && !hideText && note.actions.isNotEmpty()) body.addView(LinearLayout(c).apply {
            note.actions.forEachIndexed { i, (label, go) ->
                addView(TextView(c).apply { this.text = label; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(ink); gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; background = round(if (dark) 0xFF322C55.toInt() else 0xFFECE9FB.toInt(), 24f); setOnClickListener { act(go) } },
                    LinearLayout.LayoutParams(0, dp(48), 1f).apply { if (i > 0) marginStart = dp(8) })
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        body.contentDescription = "${note.app}: ${if (hideText) "New message" else "${note.title}. ${note.text}"}"
        body.setOnClickListener { act(note.open) }
        var x0 = 0f; var y0 = 0f; var moved = false
        body.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; moved = false }
                MotionEvent.ACTION_MOVE -> { val dx = e.rawX - x0; val dy = (e.rawY - y0).coerceAtMost(0f); if (abs(dx) + abs(dy) > dp(10)) moved = true; if (moved) { body.translationX = dx; body.translationY = dy; body.alpha = 1 - (abs(dx) + abs(dy)) / dp(260) } }
                MotionEvent.ACTION_UP -> if (!moved) v.performClick() else if (abs(body.translationX) + abs(body.translationY) > dp(70)) act(null) else body.animate().translationX(0f).translationY(0f).alpha(1f).setDuration(180)
                MotionEvent.ACTION_CANCEL -> body.animate().translationX(0f).translationY(0f).alpha(1f).setDuration(180)
            }
            true
        }
    }

    fun enter() { body.alpha = 0f; body.scaleX = .6f; body.scaleY = .6f; body.translationY = -dp(26).toFloat(); body.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setStartDelay(120).setDuration(480).setInterpolator(OvershootInterpolator(1.4f)) }
    fun leave() { body.animate().alpha(0f).scaleX(.7f).scaleY(.7f).translationY(-dp(20).toFloat()).setStartDelay(0).setDuration(280).setInterpolator(AccelerateInterpolator()) }
}
