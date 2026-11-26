package com.yinling.hotline

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The floating surface, in the shape the latest RikkaHub uses: a small round bubble that can be
 * dragged to either side, and a card that hangs from the top when opened.
 *
 * The two are separate windows on purpose. The old implementation morphed one window between a
 * wide text pill and a card, which is why the collapsed state kept half the screen covered and had
 * to carry its status as text. A 56 dp bubble plus a status dot says the same thing without
 * competing with whatever app the person is in, and the expanded card can use the whole width for a
 * header, a scrollable body and a fixed footer.
 *
 * Everything else is unchanged on purpose: the foreground service, the notification, hiding itself
 * in our own app or during an agent action, the auto-open rules, and the session actions.
 */
class OverlayService : Service() {
    companion object {
        private var active: WeakReference<OverlayService>? = null

        /** Hidden for the duration of one action, so our own panel does not appear in screenshots. */
        private var hiddenForAction = false

        /** Hidden while the elder is looking at our own screen, which says the same thing already. */
        private var hiddenInApp = false

        fun hideForAction(hide: Boolean) {
            hiddenForAction = hide
            // Coming back from a single agent action: reappear without a spring, or every action
            // would blink the bubble.
            active?.get()?.updateVisibility(animateBubble = false)
        }

        fun setHiddenInApp(hide: Boolean) {
            hiddenInApp = hide
            // Leaving our own app and returning to another app: a small spring reads as natural.
            active?.get()?.updateVisibility(animateBubble = !hide)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var window: WindowManager
    private var collector: Job? = null
    private var speakerCollector: Job? = null

    private var bubbleView: FrameLayout? = null
    private var bubbleDot: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelRoot: FrameLayout? = null
    private var panelView: LinearLayout? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelShown = false

    private var expanded = false
    private var openedWhileWorking = false
    private var lastShape: String? = null
    private var lastPhase: TaskPhase? = null
    private var lastCircleMessageId: Int? = null

    private var pulse: ObjectAnimator? = null

    /** True while a bubble/panel transition is running, so the breathing loop does not fight it. */
    private var transitioning = false

    /** Set for the one render that turns an acknowledged task into the floating window's home. */
    private var keepIdlePanel = false

    private var lastAccessibilityNudge = 0L

    private var dragging = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var downX = 0
    private var downY = 0

    private val session get() = (application as HotlineApp).session

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Foreground from the first moment: it is what keeps this process — and with it the
        // accessibility service — from being killed in the background.
        Notices.ensureChannels(this)
        startForeground(Notices.ID_ALIVE, Notices.alive(this, "正在守护"))
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        active = WeakReference(this)
        if (bubbleView == null) setupWindows()
        render(session.state.value)
        updateVisibility()
        return START_STICKY
    }

    private fun setupWindows() {
        window = getSystemService(WINDOW_SERVICE) as WindowManager
        installBubble()
        installPanel()
        collector = scope.launch {
            session.state.collect { state -> render(state) }
        }
        speakerCollector = scope.launch {
            session.speaking.collect { render(session.state.value) }
        }
        // The panel has to redraw when the conversation state changes, not only when the task does.
        session.voice.onStateChanged = { render(session.state.value) }
        scope.launch { watchAccessibility() }
    }

    // ------------------------------------------------------------------ windows

    private fun installBubble() {
        val size = dp(56)
        val bubble = FrameLayout(this).apply {
            contentDescription = "展开银龄智办接线台"
            // The badge sits on the circle's rim; clipping to the circular outline cut it in half.
            clipToOutline = false
            // A slight tonal gradient gives the circle dimension; a flat fill read as a sticker.
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(OverlayUi.brand, OverlayUi.brandDeep),
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), Color.WHITE)
            }
            elevation = dp(8).toFloat()
            setOnTouchListener(bubbleTouch())
            addView(
                ImageView(this@OverlayService).apply {
                    setImageDrawable(packageManager.getApplicationIcon(packageName))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                },
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                    .apply { setMargins(dp(11), dp(11), dp(11), dp(11)) },
            )
            addView(
                View(this@OverlayService).apply {
                    background = statusDotDrawable(OverlayUi.attention)
                    // The badge is a notification mark, not a permanent decoration: hidden until
                    // something is actually waiting for the person.
                    visibility = View.GONE
                },
                FrameLayout.LayoutParams(dp(18), dp(18), Gravity.TOP or Gravity.END)
                    .apply { topMargin = dp(2); rightMargin = dp(2) },
            )
            visibility = View.GONE
        }
        bubbleDot = bubble.getChildAt(1)

        val prefs = getSharedPreferences("overlay", MODE_PRIVATE)
        val lp = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("bubble_x", screenWidth() - size - dp(10))
                .coerceIn(0, screenWidth() - size)
            y = prefs.getInt("bubble_y", (screenHeight() * 0.42f).toInt())
                .coerceIn(statusBarHeight() + dp(4), screenHeight() - size - dp(8))
        }
        window.addView(bubble, lp)
        bubbleView = bubble
        bubbleParams = lp
    }

    private fun installPanel() {
        // The window is larger than the card by a transparent inset. Without that margin the
        // elevation shadow is clipped at the window bounds and the panel looks pasted on; with it,
        // the card floats the way a system sheet does.
        val margin = dp(16)
        val root = FrameLayout(this).apply {
            setPadding(margin, margin, margin, margin)
            visibility = View.GONE
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(Color.WHITE)
                setStroke(dp(1), OverlayUi.line)
            }
            elevation = dp(14).toFloat()
            clipToOutline = true
            // No card padding: the header and body pad themselves so the footer band can run
            // edge-to-edge inside the rounded card.
            setPadding(0, 0, 0, 0)
        }
        root.addView(
            card,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        val lp = WindowManager.LayoutParams(
            // Never wider than the screen: the margin exists for the shadow, not to push the window
            // off both edges.
            minOf(screenWidth(), panelWidth() + margin * 2),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = statusBarHeight() + dp(8) - margin
        }
        window.addView(root, lp)
        panelRoot = root
        panelView = card
        panelParams = lp
    }

    /** A round status dot with a white ring, the same signal shape as the home screen. */
    private fun statusDotDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        setStroke(dp(2), Color.WHITE)
    }

    // ------------------------------------------------------------------ dragging

    private fun bubbleTouch(): View.OnTouchListener {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        return View.OnTouchListener { _, event ->
            val params = bubbleParams ?: return@OnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    downX = params.x
                    downY = params.y
                    dragging = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).roundToInt()
                    val dy = (event.rawY - downRawY).roundToInt()
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        val maxX = screenWidth() - dp(56)
                        val minY = statusBarHeight() + dp(4)
                        val maxY = screenHeight() - dp(56) - dp(8)
                        params.x = (downX + dx).coerceIn(0, maxX)
                        params.y = (downY + dy).coerceIn(minY, maxY)
                        window.updateViewLayout(bubbleView, params)
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        val targetX = snapBubble(params)
                        // Persist where the snap will leave it, not where the finger lifted.
                        getSharedPreferences("overlay", MODE_PRIVATE).edit()
                            .putInt("bubble_x", targetX)
                            .putInt("bubble_y", params.y)
                            .apply()
                    } else {
                        togglePanel()
                    }
                    dragging = false
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    true
                }

                else -> false
            }
        }
    }

    /** Lets go into the nearer side of the screen, so the bubble never floats mid-screen. */
    private fun snapBubble(params: WindowManager.LayoutParams): Int {
        val targetX = if (params.x + dp(56) / 2 < screenWidth() / 2) dp(6) else screenWidth() - dp(56) - dp(6)
        val startX = params.x
        ValueAnimator.ofInt(startX, targetX).apply {
            duration = 180
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                params.x = animator.animatedValue as Int
                bubbleView?.let { runCatching { window.updateViewLayout(it, params) } }
            }
            start()
        }
        return targetX
    }

    private fun togglePanel() {
        expanded = true
        openedWhileWorking = session.state.value.phase == TaskPhase.WORKING
        render(session.state.value)
    }

    // ------------------------------------------------------------------ render

    private fun render(state: SessionState) {
        // Defence in depth: several callers are callbacks from audio threads, and a floating panel
        // touched from the wrong thread takes the whole process down.
        if (Looper.myLooper() != Looper.getMainLooper()) {
            scope.launch { render(state) }
            return
        }
        if (bubbleView == null) return

        val phaseChanged = state.phase != lastPhase
        if (phaseChanged) {
            Notices.updateTaskAttention(this, state.hasPendingApproval || state.phase == TaskPhase.ASKING)
        }
        val circleMessage = state.circleMessage
        val circleChanged = circleMessage?.id != lastCircleMessageId

        // Anything that waits for the person opens the panel by itself — but only when the
        // situation changes. Forcing it open on every update meant "知道了" could never close a
        // finished task: the panel re-opened itself immediately.
        if (circleMessage != null) {
            if (circleChanged) expanded = true
        } else if (state.phase in AUTO_EXPAND) {
            if (phaseChanged) expanded = true
        } else if (state.phase == TaskPhase.WORKING) {
            // While it works, stay collapsed unless the person deliberately opened it: an open card
            // covers part of the page the agent reads from a screenshot.
            if (!phaseChanged) expanded = openedWhileWorking
            if (phaseChanged) openedWhileWorking = false
        } else {
            openedWhileWorking = false
            // A card auto-opened for a paused/question state must not stay open after the task ends:
            // the person is left with a panel about nothing. A person who opened it by hand still
            // keeps it open (that render does not change the phase).
            if (phaseChanged && state.phase == TaskPhase.IDLE && !keepIdlePanel) expanded = false
        }

        val shape = "${state.phase}|$expanded|${state.step}|${state.goal}|${state.message}|${state.options}|" +
            "${circleMessage?.id}|${session.voice.state.value}|${session.speaking.value}"
        if (shape == lastShape) {
            updateBubble(state)
            Notices.updateAlive(this, pillLabel(state))
            return
        }
        lastShape = shape
        lastPhase = state.phase
        lastCircleMessageId = circleMessage?.id
        Notices.updateAlive(this, pillLabel(state))
        updateBubble(state)
        if (hiddenInApp || hiddenForAction) {
            // Build the content anyway: it must be ready the moment the window is allowed back.
            if (expanded) buildPanel(state, circleMessage)
            forceHidden()
        } else if (expanded) {
            buildPanel(state, circleMessage)
            ensurePanel()
        } else {
            collapsePanel()
        }
    }

    private fun updateBubble(state: SessionState) {
        val dot = bubbleDot
        if (dot != null) {
            val waiting = needsBadge(state)
            if (waiting) {
                dot.background = statusDotDrawable(
                    if (state.phase == TaskPhase.CANNOT) OverlayUi.problem else OverlayUi.attention,
                )
                if (dot.visibility != View.VISIBLE) {
                    dot.visibility = View.VISIBLE
                    dot.alpha = 0f
                    dot.scaleX = 0.3f
                    dot.scaleY = 0.3f
                    dot.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(240)
                        .setInterpolator(OvershootInterpolator(1.4f))
                        .start()
                }
            } else if (dot.visibility != View.GONE) {
                dot.animate().cancel()
                dot.visibility = View.GONE
            }
        }
        if (state.phase == TaskPhase.WORKING && !expanded) startPulse() else stopPulse()
    }

    /**
     * True when the badge should be shown: something is waiting for the person or a result is ready.
     *
     * Ambient states (idle, working, a pause the person caused themselves) do not get a mark, or it
     * would be on all the time and stop meaning anything.
     */
    private fun needsBadge(state: SessionState): Boolean = when {
        state.circleMessage != null -> true
        state.awaitingReview -> true
        state.phase == TaskPhase.ASKING ||
            state.phase == TaskPhase.CONFIRMING ||
            state.phase == TaskPhase.NEEDS_PERSON ||
            state.phase == TaskPhase.NEEDS_FAMILY ||
            state.phase == TaskPhase.CANNOT ||
            state.phase == TaskPhase.COMPLETED -> true
        else -> false
    }

    private fun startPulse() {
        val view = bubbleView ?: return
        if (pulse != null || transitioning) return
        if (view.visibility != View.VISIBLE) return
        pulse = ObjectAnimator.ofFloat(view, "alpha", 1f, 0.55f).apply {
            duration = 900
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun stopPulse() {
        pulse?.cancel()
        pulse = null
        bubbleView?.alpha = 1f
    }

    private fun bubbleTone(state: SessionState): Int = when {
        state.circleMessage != null -> OverlayUi.brand
        state.phase == TaskPhase.CANNOT -> OverlayUi.problem
        state.awaitingReview -> OverlayUi.attention
        state.phase == TaskPhase.ASKING ||
            state.phase == TaskPhase.CONFIRMING ||
            state.phase == TaskPhase.NEEDS_PERSON ||
            state.phase == TaskPhase.NEEDS_FAMILY ||
            state.phase == TaskPhase.PAUSED -> OverlayUi.attention
        state.phase == TaskPhase.COMPLETED -> OverlayUi.good
        state.phase == TaskPhase.WORKING -> OverlayUi.inkSoft
        else -> OverlayUi.brand
    }

    // ------------------------------------------------------------------ panel content

    /** A hairline under the header: it separates status from content without a second card. */
    private fun divider(): View = View(this).apply {
        setBackgroundColor(0x14000000)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
    }

    private fun buildPanel(state: SessionState, circleMessage: PendingMessage?) {
        val panel = panelView ?: return
        panel.removeAllViews()
        panel.addView(header(state))
        panel.addView(
            divider(),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1),
            ).apply {
                topMargin = dp(10)
                bottomMargin = dp(12)
                leftMargin = dp(20)
                rightMargin = dp(20)
            },
        )
        if (state.phase == TaskPhase.WORKING) {
            // A moving hairline: the person can see that something is happening even when the
            // text has not changed between steps.
            panel.addView(
                android.widget.ProgressBar(
                    this,
                    null,
                    android.R.attr.progressBarStyleHorizontal,
                ).apply {
                    isIndeterminate = true
                    indeterminateTintList = android.content.res.ColorStateList.valueOf(OverlayUi.brand)
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(3),
                ).apply {
                    leftMargin = dp(20)
                    rightMargin = dp(20)
                    topMargin = dp(2)
                    bottomMargin = dp(8)
                },
            )
        }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        buildBody(body, state, circleMessage)
        val scroll = MaxHeightScrollView(this).apply {
            // The card must stay below the status bar and above the navigation area; the middle
            // scrolls so a long answer never stretches the window off the screen.
            maxHeightPx = maxOf(dp(150), (screenHeight() * 0.68f).toInt() - dp(210))
            isFillViewport = false
            addView(
                body,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        panel.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                leftMargin = dp(20)
                rightMargin = dp(20)
            },
        )
        panel.addView(
            divider(),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1),
            ).apply { topMargin = dp(14) },
        )
        panel.addView(
            footer(state, circleMessage),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
    }

    private fun header(state: SessionState): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(18), dp(20), 0)
        addView(OverlayUi.dot(this@OverlayService, bubbleTone(state), 12))
        addView(
            OverlayUi.text(this@OverlayService, pillLabel(state), 20f, OverlayUi.ink, bold = true).apply {
                setPadding(dp(10), 0, dp(8), 0)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        if (canReplay(state, state.circleMessage)) {
            addView(
                iconButton(R.drawable.ic_speaker, "再念一遍") { session.replayCurrent() },
                LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(2) },
            )
        }

        addView(
            OverlayUi.quiet(this@OverlayService, "收起") {
                expanded = false
                openedWhileWorking = false
                render(session.state.value)
            },
        )
    }

    /**
     * A small icon beside the title: replay, copy or share the line it belongs to.
     *
     * Icons sit on the content instead of adding text buttons to the action row, where they would
     * compete with the real decisions.
     */
    private fun iconButton(drawable: Int, description: String, onClick: () -> Unit): FrameLayout =
        FrameLayout(this).apply {
            val tv = android.util.TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
            background = if (tv.resourceId != 0) getDrawable(tv.resourceId) else null
            isClickable = true
            contentDescription = description
            addView(
                ImageView(this@OverlayService).apply {
                    setImageResource(drawable)
                    setColorFilter(OverlayUi.brandDeep)
                },
                FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER),
            )
            setOnClickListener { onClick() }
        }

    private fun buildBody(body: LinearLayout, state: SessionState, circleMessage: PendingMessage?) {
        if (circleMessage != null) {
            familyCard(body, circleMessage)
            return
        }
        val isResult = state.phase == TaskPhase.COMPLETED || state.phase == TaskPhase.CANNOT
        val isPersonStep = state.phase == TaskPhase.NEEDS_PERSON ||
            (state.phase == TaskPhase.PAUSED && state.needsPersonStep && !state.awaitingReview)
        if (!isResult && !isPersonStep && !state.awaitingReview) {
            if (state.goal.isNotBlank()) {
                body.addView(OverlayUi.text(this, state.goal, Elder.hint.value, OverlayUi.inkSoft, maxLines = 2))
                body.addView(OverlayUi.gap(this, 6))
            }
            if (state.message.isNotBlank()) {
                body.addView(OverlayUi.markdown(this, state.message, Elder.body.value, OverlayUi.ink))
            }
        }
        when {
            state.phase == TaskPhase.ASKING && state.options.isNotEmpty() -> {
                // One tap answers. The overlay window is not focusable, so typing here is not an
                // option; big buttons are what makes answering possible without leaving the app.
                state.options.forEach { option ->
                    body.addView(
                        OverlayUi.option(this, option) { answerWith(option) },
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(50),
                        ).apply { topMargin = dp(8) },
                    )
                }
            }

            state.phase == TaskPhase.COMPLETED || state.phase == TaskPhase.CANNOT ->
                resultBody(body, state)

            state.awaitingReview -> unverifiedBody(body, state)

            isPersonStep -> personStepBody(body, state)
        }
    }

    private fun resultBody(body: LinearLayout, state: SessionState) {
        val done = state.phase == TaskPhase.COMPLETED
        val accent = if (done) OverlayUi.good else OverlayUi.attention
        val tint = if (done) OverlayUi.doneTint else OverlayUi.waitTint
        body.addView(
            OverlayUi.text(
                this,
                (if (done) "✓ " else "! ") + statusText(state.phase),
                Elder.status.value,
                accent,
                bold = true,
            ),
        )
        body.addView(OverlayUi.gap(this, 6))
        if (state.goal.isNotBlank()) {
            body.addView(OverlayUi.text(this, state.goal, Elder.hint.value, OverlayUi.inkSoft, maxLines = 2))
        }
        accentBlock(body, state.message, tint, accent)
    }

    private fun unverifiedBody(body: LinearLayout, state: SessionState) {
        body.addView(OverlayUi.text(this, "结果请您看一眼", Elder.status.value, OverlayUi.attention, bold = true))
        body.addView(OverlayUi.gap(this, 8))
        accentBlock(body, state.message, OverlayUi.waitTint, OverlayUi.attention)
    }

    private fun personStepBody(body: LinearLayout, state: SessionState) {
        body.addView(OverlayUi.text(this, statusText(TaskPhase.NEEDS_PERSON), Elder.status.value, OverlayUi.attention, bold = true))
        body.addView(OverlayUi.gap(this, 8))
        accentBlock(body, state.message, OverlayUi.waitTint, OverlayUi.attention)
    }

    /**
     * A tinted answer block with a coloured left rule.
     *
     * The conclusion is the thing the person has to read; the rule and tint separate it from the
     * running commentary without turning it into a second card.
     */
    private fun accentBlock(body: LinearLayout, text: String, tint: Int, accent: Int) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(tint)
            }
        }
        row.addView(
            View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(2).toFloat()
                    setColor(accent)
                }
            },
            LinearLayout.LayoutParams(dp(3), LinearLayout.LayoutParams.MATCH_PARENT),
        )
        row.addView(
            OverlayUi.markdown(this, text, Elder.body.value, OverlayUi.ink).apply {
                setPadding(dp(12), 0, 0, 0)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        body.addView(
            row,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) },
        )
    }

    private fun familyCard(body: LinearLayout, message: PendingMessage) {
        val sender = message.from.ifBlank { "家人" }
        val isMessage = message.kind == "message"
        body.addView(
            OverlayUi.text(
                this,
                if (isMessage) "家人留言" else "家人的回应",
                Elder.status.value,
                OverlayUi.brand,
                bold = true,
            ),
        )
        body.addView(
            OverlayUi.text(
                this,
                if (isMessage) "来自 $sender" else "$sender 来处理了",
                Elder.hint.value,
                OverlayUi.inkSoft,
            ),
        )
        if (!isMessage && message.title.isNotBlank()) {
            body.addView(OverlayUi.text(this, message.title, Elder.heading.value, OverlayUi.ink, bold = true))
        }
        if (message.body.isNotBlank()) {
            val block = OverlayUi.markdown(this, message.body, Elder.body.value, OverlayUi.ink).apply {
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(OverlayUi.doneTint)
                }
            }
            body.addView(
                block,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8) },
            )
        }
    }

    // ------------------------------------------------------------------ footer

    /** Whether "再念一遍" has something to repeat. */
    private fun canReplay(state: SessionState, circleMessage: PendingMessage?): Boolean =
        circleMessage != null || state.message.isNotBlank()

    private fun footer(state: SessionState, circleMessage: PendingMessage?): LinearLayout {
        // A faintly tinted action band, separated by a hairline: the actions read as a footer
        // instead of floating in the same white space as the content.
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(OverlayUi.footerTint)
            setPadding(dp(20), dp(12), dp(20), dp(16))
        }
        val main = mainAction(state, circleMessage)
        // No microphone on a finished result: "知道了" is the one decision, and the extra button
        // made the card look like a form. A new request can still be spoken from the bubble.
        val mic = if (state.phase == TaskPhase.COMPLETED || state.phase == TaskPhase.CANNOT) null else micAction()
        if (main != null || mic != null) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            if (main != null && mic != null) {
                row.addView(
                    primaryButton(main.first, main.second),
                    LinearLayout.LayoutParams(0, dp(50), 1f).apply { rightMargin = dp(6) },
                )
                row.addView(
                    secondaryButton(mic.first, mic.second),
                    LinearLayout.LayoutParams(0, dp(50), 1f).apply { leftMargin = dp(6) },
                )
            } else {
                val pair = main ?: mic!!
                row.addView(
                    primaryButton(pair.first, pair.second),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(50)),
                )
            }
            footer.addView(row)
        }
        val quiet = secondaryActions(state, circleMessage).take(2)
        if (quiet.isNotEmpty()) {
            footer.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(2), 0, 0)
                    quiet.forEach { (label, action) ->
                        addView(
                            OverlayUi.quiet(this@OverlayService, label, action),
                            LinearLayout.LayoutParams(0, dp(44), 1f),
                        )
                    }
                },
            )
        }
        return footer
    }

    private fun mainAction(state: SessionState, circleMessage: PendingMessage?): Pair<String, () -> Unit>? = when {
        circleMessage != null -> "知道了" to { session.dismissCircleMessage() }
        state.phase == TaskPhase.CONFIRMING -> "确认" to { session.answer(true) }
        state.awaitingReview -> "我确认办好了" to { session.confirmReviewedResult() }
        state.phase == TaskPhase.NEEDS_PERSON ||
            (state.phase == TaskPhase.PAUSED && state.needsPersonStep) -> "我已操作，继续" to { session.resume() }
        // A finished task is acknowledged inside the floating window itself: the task is cleared and
        // the panel turns into the window's home (mic + family shortcuts), without pulling up the
        // app main screen or dumping the person back onto a bare bubble.
        state.phase == TaskPhase.COMPLETED -> "知道了" to {
            session.finish()
            showFloatingHome()
        }
        // A refusal is acknowledged the same way, but the task is kept: if the person opens the app
        // later the home card still offers 接着办 or 结束.
        state.phase == TaskPhase.CANNOT -> "知道了" to { collapseToHome() }
        state.phase == TaskPhase.WORKING -> "暂停办理" to { session.stop() }
        state.phase == TaskPhase.ASKING -> "回答" to { openHome() }
        state.phase.isResumable() -> "接着办" to { session.resume() }
        else -> null
    }

    private fun micAction(): Pair<String, () -> Unit>? {
        val server = session.server
        if (!server.isConfigured() || !server.speechEnabled) return null
        return when (session.voice.state.value) {
            VoiceSession.State.TRANSCRIBING -> "正在听懂…" to { }
            VoiceSession.State.LISTENING -> "结束对话" to { toggleMic() }
            VoiceSession.State.RECORDING -> "我在听…" to { toggleMic() }
            VoiceSession.State.OFF -> "说一句话" to { toggleMic() }
        }
    }

    private fun secondaryActions(
        state: SessionState,
        circleMessage: PendingMessage?,
    ): List<Pair<String, () -> Unit>> = buildList {
        if (circleMessage != null) {
            add("打开" to { openHome() })
            return@buildList
        }
        when {
            state.phase == TaskPhase.CONFIRMING -> add("取消" to { session.answer(false) })
            state.awaitingReview -> {
                add("接着办" to { session.resume() })
                add("结束" to { session.finish() })
            }

            state.phase == TaskPhase.NEEDS_PERSON -> {
                add("暂停办理" to { session.stop() })
                add("打开" to { openHome() })
            }

            state.phase == TaskPhase.PAUSED -> {
                add("打开" to { openHome() })
                add("结束" to { session.finish() })
            }

            state.phase == TaskPhase.COMPLETED -> {
                add("复制结果" to { session.copyResult() })
                add("分享给家人" to { session.shareResult() })
            }

            state.phase == TaskPhase.CANNOT -> {
                add("复制结果" to { session.copyResult() })
                add("找家人" to { familyAction(state) })
            }

            state.phase == TaskPhase.WORKING -> {
                add("打开" to { openHome() })
                add("找家人" to { familyAction(state) })
            }

            else -> {
                add("打开" to { openHome() })
                add("找家人" to { familyAction(state) })
            }
        }
    }

    private fun primaryButton(label: String, onClick: () -> Unit): Button =
        OverlayUi.button(this, label, primary = true, onClick = onClick)

    private fun secondaryButton(label: String, onClick: () -> Unit): Button =
        OverlayUi.button(this, label, primary = false, onClick = onClick, compact = true)

    private fun answerWith(option: String) {
        session.answerQuestion(option)
    }

    private fun familyAction(state: SessionState) {
        if (!session.hasHelpChannel()) openHome()
        else session.requestHelp(state.goal, state.message)
    }

    // ------------------------------------------------------------------ show / hide

    /**
     * Opens the card.
     *
     * The bubble shrinks away first and the card fades in just after it, so the eye follows one
     * object turning into the other instead of two windows toggling. Re-rendering while the card is
     * already open only refreshes its content: animating on every step made the panel flicker.
     */
    private fun ensurePanel() {
        val panel = panelView ?: return
        val root = panelRoot ?: return
        val bubble = bubbleView ?: return
        if (panelShown) return
        panelShown = true
        transitioning = true
        stopPulse()
        bubble.animate().cancel()
        bubble.animate()
            .alpha(0f)
            .scaleX(0.6f)
            .scaleY(0.6f)
            .setDuration(130)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction {
                bubble.visibility = View.GONE
                bubble.alpha = 1f
                bubble.scaleX = 1f
                bubble.scaleY = 1f
            }
            .start()
        root.visibility = View.VISIBLE
        panel.animate().cancel()
        panel.alpha = 0f
        panel.scaleX = 0.96f
        panel.scaleY = 0.96f
        panel.translationY = -dp(12).toFloat()
        panel.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setStartDelay(55)
            .setDuration(260)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction { transitioning = false }
            .start()
    }

    /** Closes the card into the bubble, with the same choreography in reverse. */
    private fun collapsePanel() {
        val panel = panelView ?: return
        val root = panelRoot ?: return
        if (!panelShown) {
            root.visibility = View.GONE
            if (bubbleView?.visibility != View.VISIBLE) {
                revealBubble(session.state.value, animated = true)
            }
            return
        }
        panelShown = false
        transitioning = true
        panel.animate().cancel()
        panel.animate()
            .alpha(0f)
            .scaleX(0.96f)
            .scaleY(0.96f)
            .translationY(-dp(10).toFloat())
            .setDuration(160)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction {
                root.visibility = View.GONE
                panel.alpha = 1f
                panel.scaleX = 1f
                panel.scaleY = 1f
                panel.translationY = 0f
                revealBubble(session.state.value, animated = true)
            }
            .start()
    }

    /**
     * Brings the bubble back.
     *
     * A spring with a touch of overshoot: the bubble is a physical object coming back, not a UI
     * element fading in. It restarts the breathing loop when the agent is working.
     */
    private fun revealBubble(state: SessionState, animated: Boolean) {
        val bubble = bubbleView ?: return
        if (hiddenInApp || hiddenForAction) {
            forceHidden()
            return
        }
        bubble.animate().cancel()
        bubble.visibility = View.VISIBLE
        if (!animated) {
            bubble.alpha = 1f
            bubble.scaleX = 1f
            bubble.scaleY = 1f
            updateBubble(state)
            return
        }
        transitioning = true
        bubble.alpha = 0f
        bubble.scaleX = 0.6f
        bubble.scaleY = 0.6f
        bubble.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(260)
            .setInterpolator(OvershootInterpolator(1.25f))
            .withEndAction {
                transitioning = false
                updateBubble(state)
            }
            .start()
    }

    /** Both windows go away at once: our own screen or an agent action is covering things. */
    private fun forceHidden() {
        val bubble = bubbleView ?: return
        val panel = panelView ?: return
        val root = panelRoot ?: return
        transitioning = false
        stopPulse()
        bubble.animate().cancel()
        panel.animate().cancel()
        val visibility = if (hiddenForAction) View.INVISIBLE else View.GONE
        bubble.visibility = visibility
        root.visibility = visibility
    }

    private fun updateVisibility(animateBubble: Boolean = false) {
        if (bubbleView == null) return
        if (hiddenInApp || hiddenForAction) {
            forceHidden()
            return
        }
        restoreVisibility(animateBubble)
    }

    /** Puts both windows back in the shape the last render left them, without replaying a transition. */
    private fun restoreVisibility(animateBubble: Boolean) {
        val bubble = bubbleView ?: return
        val panel = panelView ?: return
        val root = panelRoot ?: return
        bubble.animate().cancel()
        panel.animate().cancel()
        if (expanded && panelShown) {
            bubble.visibility = View.GONE
            root.visibility = View.VISIBLE
            panel.alpha = 1f
            panel.scaleX = 1f
            panel.scaleY = 1f
            panel.translationY = 0f
        } else {
            root.visibility = View.GONE
            val needsReveal = bubble.visibility != View.VISIBLE
            revealBubble(session.state.value, animated = animateBubble && needsReveal)
        }
    }

    // ------------------------------------------------------------------ actions

    /** Opens or closes the conversation; the session itself handles listening and interruption. */
    private fun toggleMic() {
        if (session.voice.state.value == VoiceSession.State.TRANSCRIBING) return
        if (session.voice.isActive) {
            session.voice.stop()
            render(session.state.value)
            return
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            // The panel cannot ask for a permission; the home screen can.
            Toast.makeText(this, "请先在首页允许使用麦克风。", Toast.LENGTH_LONG).show()
            openHome()
            return
        }
        session.voice.start()
        render(session.state.value)
    }

    /** The floating window's own home: an idle panel with the microphone and the quiet shortcuts. */
    private fun showFloatingHome() {
        expanded = true
        openedWhileWorking = false
        keepIdlePanel = true
        render(session.state.value)
        keepIdlePanel = false
    }

    /** Collapses back to the bubble (used when a refusal is acknowledged). */
    private fun collapseToHome() {
        expanded = false
        openedWhileWorking = false
        render(session.state.value)
    }

    /** Opens the app's full home screen. Only an explicit "打开银龄智办" does this now. */
    private fun openHome() {
        collapseToHome()
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ------------------------------------------------------------------ labels

    /**
     * The one-line status used by the bubble dot and the card header.
     *
     * An elderly person left staring at an unmoving phone for a minute assumes it is broken; the
     * same words as the home screen keep the two surfaces from drifting apart.
     */
    private fun pillLabel(state: SessionState): String = when {
        state.circleMessage != null -> "家人留言"
        session.speaking.value -> "正在说…"
        session.voice.state.value == VoiceSession.State.RECORDING -> "正在听…"
        session.voice.state.value == VoiceSession.State.TRANSCRIBING -> "正在听懂…"
        state.awaitingReview -> "待您确认"
        state.needsPersonStep -> "等您操作"
        state.phase == TaskPhase.WORKING && state.step > 0 -> "正在办 · 第 ${state.step} 步"
        state.phase == TaskPhase.WORKING -> "正在办"
        state.phase == TaskPhase.IDLE -> "银龄"
        else -> statusText(state.phase)
    }

    // ------------------------------------------------------------------ geometry

    private fun panelWidth(): Int =
        (screenWidth() - dp(24)).coerceAtMost(dp(560))

    private fun screenWidth(): Int = resources.displayMetrics.widthPixels

    private fun screenHeight(): Int = resources.displayMetrics.heightPixels

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** Height of the status bar, so the card hangs just below the camera cut-out area. */
    private fun statusBarHeight(): Int {
        val wm = getSystemService(WindowManager::class.java)
        return wm?.currentWindowMetrics?.windowInsets
            ?.getInsets(WindowInsets.Type.statusBars())
            ?.top ?: dp(28)
    }

    // ------------------------------------------------------------------ background duties

    /**
     * Watches the one thing this app cannot repair by itself.
     *
     * Nothing an app can do re-enables its own accessibility service, so a drop is not something to
     * paper over: it is something to notice quickly and hand back to the person, because while it
     * lasts the app is blind — and a watch that is blind must not pretend to be watching.
     */
    private suspend fun watchAccessibility() {
        var misses = 0
        val server = ServerClient(applicationContext as HotlineApp)
        val peace = (application as HotlineApp).peace
        while (true) {
            delay(ACCESSIBILITY_CHECK_MS)
            checkInWithTheCircle(server)
            runCatching { peace.tick() }
                .onFailure { LoopLog.event("[peace] 定时检查失败：${it.message}") }
            if (ScreenAccessService.isRunning()) {
                misses = 0
                Notices.clearAccessibility(this)
                continue
            }
            val enabled = ScreenAccessService.isEnabled(this)
            val now = System.currentTimeMillis()
            if (now - lastAccessibilityNudge < ACCESSIBILITY_NUDGE_MS) continue
            misses++
            LoopLog.event("[health] 无障碍未运行（已启用=$enabled，连续 $misses 次）")
            if (misses >= ACCESSIBILITY_MISSES_BEFORE_NUDGE) {
                Notices.postAccessibilityOff(this)
                lastAccessibilityNudge = now
                misses = 0
            }
        }
    }

    private suspend fun checkInWithTheCircle(server: ServerClient) {
        if (!server.isConfigured()) return
        val due = System.currentTimeMillis() - server.lastHeartbeatAt >= server.heartbeatSeconds * 1000L
        if (!due) return
        runCatching {
            val watching = ScreenAccessService.isRunning()
            val pending = server.heartbeat(note = if (watching) "看护中" else "无障碍未运行")
            pending.forEach { message ->
                LoopLog.event("[server] 收到 ${message.kind}：${message.title} ${message.body}")
            }
            if (pending.isNotEmpty()) session.receiveCircleMessages(pending)
            session.retryCircleAcks()
        }.onFailure { LoopLog.event("[server] 心跳失败：${it.message}") }
    }

    override fun onDestroy() {
        Notices.updateTaskAttention(this, false)
        pulse?.cancel()
        pulse = null
        if (active?.get() === this) active = null
        collector?.cancel()
        speakerCollector?.cancel()
        scope.cancel()
        if (::window.isInitialized) {
            bubbleView?.let { runCatching { window.removeView(it) } }
            panelView?.let { runCatching { window.removeView(it) } }
        }
        bubbleView = null
        panelView = null
        super.onDestroy()
    }
}

/** A ScrollView that never grows past a cap, so the card always fits between the system bars. */
private class MaxHeightScrollView(context: Context) : ScrollView(context) {
    var maxHeightPx: Int = Int.MAX_VALUE

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val capped = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
        super.onMeasure(widthMeasureSpec, capped)
    }
}

private const val ACCESSIBILITY_CHECK_MS = 60_000L
private const val ACCESSIBILITY_NUDGE_MS = 60 * 60_000L
private const val ACCESSIBILITY_MISSES_BEFORE_NUDGE = 3

private val AUTO_EXPAND = setOf(
    TaskPhase.CONFIRMING, TaskPhase.NEEDS_FAMILY, TaskPhase.ASKING, TaskPhase.NEEDS_PERSON,
    // A finished task must show its conclusion by itself: staying collapsed hides the answer,
    // which is the whole point of the task.
    TaskPhase.COMPLETED, TaskPhase.CANNOT,
    // Stopped at a step only the person may do (payment, verification, sending): they have to be
    // told, and offered a way to continue once they have done it.
    TaskPhase.PAUSED,
)

private fun TaskPhase.isResumable(): Boolean =
    this == TaskPhase.PAUSED || this == TaskPhase.CANNOT || this == TaskPhase.NEEDS_PERSON
