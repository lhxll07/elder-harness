package com.yinling.hotline


import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yinling.hotline.settings.SettingsScreen

class MainActivity : ComponentActivity() {
    private val session get() = (application as HotlineApp).session
    private var permissionVersion by mutableIntStateOf(0)
    private var approvalAfterStop = false

    /**
     * Whether this phone can turn speech into text for us.
     *
     * Speech recognition is a *service* on Android (`RecognitionService`), not an activity, so the
     * official check is used first; the activity form is only a fallback for phones that ship the
     * old system dialog. A phone whose keyboard has a microphone but which exposes no service — this
     * one — correctly reports false, and the button offers the keyboard route instead.
     */
    private fun hasSpeechRecognizer(): Boolean = runCatching {
        android.speech.SpeechRecognizer.isRecognitionAvailable(this) ||
            packageManager.queryIntentActivities(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), 0).isNotEmpty()
    }.getOrDefault(false)

    /**
     * Our own screen already shows the state, so the floating panel would only sit on top of it —
     * including on top of the one button the elder is supposed to press.
     */
    override fun onResume() {
        super.onResume()
        permissionVersion++
        OverlayService.setHiddenInApp(true)
    }

    override fun onPause() {
        super.onPause()
        OverlayService.setHiddenInApp(false)
    }

    override fun onStop() {
        super.onStop()
        if (approvalAfterStop) {
            approvalAfterStop = false
            session.answer(true)
        }
    }

    private fun confirmAndReturn(approved: Boolean) {
        if (!approved) {
            session.answer(false)
            return
        }
        approvalAfterStop = true
        if (!moveTaskToBack(true)) {
            approvalAfterStop = false
            Toast.makeText(this, "未能返回原页面，请回到原页面后再确认。", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * The deliberate way out.
     *
     * Swiping the app out of recents intentionally does not stop the guardian: the floating panel is
     * a foreground service, so the elder keeps the help channel even if the task list is cleared. That
     * makes an explicit exit necessary — stop the service (with it the bubble and the notification),
     * hang up the microphone, and remove the task.
     */
    private fun exitApp() {
        session.voice.stop()
        session.stop()
        stopService(Intent(this, OverlayService::class.java))
        getSystemService(android.app.NotificationManager::class.java)?.cancel(Notices.ID_ALIVE)
        finishAndRemoveTask()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleDebugIntent()
        // Opening the app once is enough to put the守护 in place.
        startOverlay()
        // A spoken instruction starts a task, so this screen gets out of the way; the floating panel
        // is what stays visible while the assistant works in other apps.
        session.onSpokenInstructionHandled = {
            runCatching {
                startOverlay()
                moveTaskToBack(true)
            }
        }
        setContent {
            val state by session.state.collectAsState()
            val hotline = application as HotlineApp
            val scope = rememberCoroutineScope()
            var settings by rememberSaveable { mutableStateOf(false) }
            var familyMode by rememberSaveable { mutableStateOf(false) }
            var request by remember { mutableStateOf(state.goal) }
            // Server-side recognition (iFlytek, through our server) beats the phone's own: this phone
            // owns neither a RecognitionService nor a usable engine, so its keyboard is all it has.
            var canListen by remember(permissionVersion) {
                mutableStateOf(session.server.isConfigured() && session.server.speechEnabled)
            }
            // One conversation, owned by the session: this screen only reflects it.
            val voiceState by session.voice.state.collectAsState()
            val speaking by session.speaking.collectAsState()
            val listening = voiceState != VoiceSession.State.OFF
            val transcribing = voiceState == VoiceSession.State.TRANSCRIBING
            // A phone can claim to have a speech recogniser and still fail to start it; once that has
            // happened, stop offering it and say what to do instead.
            var voiceBroken by remember { mutableStateOf(false) }
            var answer by remember { mutableStateOf("") }
            val micPermission = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { granted ->
                if (granted) session.voice.start()
            }
            LaunchedEffect(Unit) {
                runCatching { session.server.refreshSpeechStatus() }
                canListen = session.server.isConfigured() && session.server.speechEnabled
            }
            val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                val said = it.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()?.trim().orEmpty()
                if (said.isNotBlank()) {
                    request = said
                    // One tap instead of two: the person has already said what they want, so start
                    // straight away when nothing is running and nothing is missing.
                    val ready = Settings.canDrawOverlays(this) && ScreenAccessService.active != null
                    if (ready && session.state.value.goal.isBlank()) {
                        startOverlay()
                        session.start(said)
                        moveTaskToBack(true)
                    }
                }
            }
            MaterialTheme(colorScheme = lightColorScheme(
                primary = Color(0xFF087E75),
                onPrimary = Color.White,
                secondary = Color(0xFFB34C35),
                background = Color(0xFFF8FAF8),
                surface = Color.White,
            )) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    if (settings) {
                        SettingsScreen(
                            session,
                            refreshKey = permissionVersion,
                            onBack = {
                                canListen = session.server.isConfigured() && session.server.speechEnabled
                                settings = false
                            },
                            onExit = { exitApp() },
                        )
                    } else {
                        val tick = permissionVersion
                        val devMode = session.autoConfirm
                        if (familyMode) {
                            FamilyModeScreen(
                                session = session,
                                onBack = { familyMode = false },
                            )
                        } else {
                            HomePage(
                            state = state,
                            autoConfirm = devMode,
                            onQuickTask = { goal ->
                                startOverlay()
                                session.start(goal)
                                moveTaskToBack(true)
                            },
                            request = request,
                            onRequest = { request = it },
                            overlayReady = remember(tick) { Settings.canDrawOverlays(this) },
                            // "没开" means switched off in system settings, not "the binder has not
                            // attached yet": reading active != null here made the first frame after a
                            // launch show a false red "无障碍服务没开" until some state update re-rendered.
                            accessEnabled = remember(tick) { ScreenAccessService.isEnabled(this) },
                            voiceAvailable = remember(tick) { !voiceBroken && hasSpeechRecognizer() },
                            canListen = canListen,
                            listening = listening,
                            transcribing = transcribing,
                            speaking = speaking,
                            onListen = {
                                if (
                                    checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
                                    android.content.pm.PackageManager.PERMISSION_GRANTED
                                ) {
                                    micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                                } else {
                                    // Opens a conversation rather than a one-shot recording: the
                                    // microphone stays open for the reply, and closes by itself.
                                    session.voice.toggle()
                                }
                            },
                            onOverlayPermission = {
                                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                            },
                            onAccessPermission = {
                                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            },
                            onVoice = {
                                val ask = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "请说要办的事")
                                }
                                // Launching an intent nobody handles kills the app; the person is left
                                // staring at a home screen with no idea what happened.
                                try {
                                    voice.launch(ask)
                                } catch (_: android.content.ActivityNotFoundException) {
                                    voiceBroken = true
                                    Toast.makeText(
                                        this,
                                        "这个手机不能直接听，请用键盘上的话筒说话，或打字。",
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                            },
                            onStart = {
                                startOverlay()
                                session.start(request)
                                moveTaskToBack(true)
                            },
                            onResumeTask = {
                                startOverlay()
                                session.resume()
                                moveTaskToBack(true)
                            },
                            onFamily = {
                                // Never drop the elder into the installer's settings wall: if nothing
                                // is set up, say who can fix it.
                                if (!session.hasHelpChannel()) {
                                    Toast.makeText(
                                        this,
                                        "还没设置家人联系方式，请让家人帮您设置一下。",
                                        Toast.LENGTH_LONG,
                                    ).show()
                                } else {
                                    session.requestHelp(state.goal.ifBlank { "使用手机" }, state.message)
                                }
                            },
                            onCall = {
                                if (session.familyPhone.isBlank()) {
                                    Toast.makeText(this, "还没设置家人的电话号码。", Toast.LENGTH_LONG).show()
                                } else {
                                    session.call()
                                }
                            },
                            onReplay = session::replayCurrent,
                            onSettings = { settings = true },
                            onFinish = session::finish,
                            // Pausing from the circle must also hang up the microphone; otherwise
                            // the task stops but the screen keeps saying it is listening.
                            onStop = {
                                session.voice.stop()
                                session.stop()
                            },
                            onConfirm = ::confirmAndReturn,
                            answer = answer,
                            onAnswerChange = { answer = it },
                            onAnswer = { text ->
                                startOverlay()
                                session.answerQuestion(text)
                                answer = ""
                                moveTaskToBack(true)
                            },
                            onDismissCircleMessage = session::dismissCircleMessage,
                            onConfirmSuccess = session::confirmTaskSuccess,
                            onConfirmReviewed = session::confirmReviewedResult,
                            onFamilyMode = { familyMode = true },
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Debug-only entry point. Handled from both [onCreate] and [onNewIntent]: when the activity
     * is already on screen `am start` delivers a new intent instead of recreating it.
     */
    private fun handleDebugIntent() {
        val started = DebugCommand.apply(this, application as HotlineApp, DebugCommand.extras(intent))
        if (started) {
            startOverlay()
            moveTaskToBack(true)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDebugIntent()
    }

    private fun startOverlay() {
        if (!Settings.canDrawOverlays(this)) return
        // Foreground from here on: this service is what keeps the process (and with it the
        // accessibility service) alive, so it starts as soon as the app is opened, not just when a
        // task is running.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            startForegroundService(Intent(this, OverlayService::class.java))
        } else {
            startService(Intent(this, OverlayService::class.java))
        }
    }
}

/** A small speaker beside a message: repeats it for someone who did not catch it. */
@Composable
private fun ReplayIcon(onReplay: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onReplay, modifier = modifier.size(36.dp)) {
        Icon(
            painter = painterResource(R.drawable.ic_speaker),
            contentDescription = "再念一遍",
            tint = Elder.inkSoft,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun HomePage(
    state: SessionState,
    autoConfirm: Boolean,
    onQuickTask: (String) -> Unit,
    request: String,
    onRequest: (String) -> Unit,
    overlayReady: Boolean,
    accessEnabled: Boolean,
    voiceAvailable: Boolean,
    canListen: Boolean,
    listening: Boolean,
    transcribing: Boolean,
    speaking: Boolean,
    onListen: () -> Unit,
    onOverlayPermission: () -> Unit,
    onAccessPermission: () -> Unit,
    onVoice: () -> Unit,
    onStart: () -> Unit,
    onResumeTask: () -> Unit,
    onFamily: () -> Unit,
    onCall: () -> Unit,
    onReplay: () -> Unit,
    onFamilyMode: () -> Unit,
    onSettings: () -> Unit,
    onFinish: () -> Unit,
    onStop: () -> Unit,
    onConfirm: (Boolean) -> Unit,
    onDismissCircleMessage: () -> Unit,
    onConfirmSuccess: () -> Unit,
    onConfirmReviewed: () -> Unit,
    answer: String,
    onAnswerChange: (String) -> Unit,
    onAnswer: (String) -> Unit,
) {
    val hasTask = state.goal.isNotBlank()
    val busy = hasTask && state.phase == TaskPhase.WORKING
    val circleMessage = state.circleMessage
    // One line, and only when it says something the person would want to know. A message from the
    // family outranks the task, because it is short and was sent by a person waiting for a reply.
    val statusLine = when {
        circleMessage != null -> "家人有话说"
        state.awaitingReview -> "结果待您确认"
        else -> statusText(state.phase)
    }
    val tone = if (circleMessage != null) Elder.brand else statusTone(state.phase)
    var typing by remember { mutableStateOf(false) }
    var familyOptions by remember { mutableStateOf(false) }

    // targetSdk 35 draws edge-to-edge: keep the one-button screen clear of the system bars.
    Box(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(Elder.screenPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 家人模式: the left-hand mirror of the settings gear — talk to the assistant about
                // the phone instead of hunting through the settings list.
                IconButton(onClick = onFamilyMode) {
                    Icon(
                        painter = painterResource(R.drawable.ic_family),
                        contentDescription = "家人模式",
                        tint = Elder.inkSoft,
                    )
                }
                // Small and out of the way: the family sets the phone up once, the elder never needs it.
                IconButton(onClick = onSettings) {
                    Icon(Icons.Default.Settings, contentDescription = "家人设置", tint = Elder.inkSoft)
                }
            }

            // The page scrolls: a question card plus the answer field can be taller than the screen
            // on a phone with large text, and the bottom row must stay reachable. When the content
            // fits, the same block is vertically centred, which is the one-button home layout.
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val viewportHeight = maxHeight
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().heightIn(min = viewportHeight),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
            if (state.trialSkill.isNotBlank()) {
                Text("候选技巧试验 · 请勿用于真实业务", fontSize = Elder.hint, color = Elder.attention)
            }
            ElderStatusLine(statusLine, tone, modifier = Modifier.fillMaxWidth())

            Spacer(Modifier.height(Elder.gap))

            // The circle always means "the one obvious thing to do now". It used to be a dead
            // control whenever a task was paused: tapping it opened an input that was only rendered
            // when no task existed, so the biggest button on the screen did nothing.
            val resumable = state.phase == TaskPhase.PAUSED ||
                state.phase == TaskPhase.NEEDS_PERSON ||
                state.phase == TaskPhase.NEEDS_FAMILY ||
                state.phase == TaskPhase.CANNOT
            val circleCaption = when {
                circleMessage != null -> "知道了"
                // A running task owns this button: the caption has to describe what a tap does.
                // "正在听…" moves to the hint so the person still knows interruption is possible.
                transcribing -> "正在听懂…"
                busy -> "暂停办理"
                speaking -> "我在说…"
                listening -> "正在听…"
                state.phase == TaskPhase.COMPLETED -> "知道了"
                state.awaitingReview -> "我确认办好了"
                resumable -> "接着办"
                canListen || voiceAvailable -> "说给助手听"
                else -> "打字或说话"
            }
            val circleHint = when {
                circleMessage != null -> "点一下表示您看到了"
                transcribing -> "稍等一下"
                // The task owns the button; the open microphone is reported quietly here instead of
                // replacing the pause caption with "正在听…".
                busy && listening -> "正在听，您直接说话可打断；点一下暂停"
                busy -> "正在办事，点一下就停"
                speaking -> "直接开口，我会停下来听"
                listening -> "说完就停，或再点一下"
                state.phase == TaskPhase.COMPLETED -> "这件事办好了"
                state.awaitingReview -> "结果没自动核实，点一下表示您确认办好了"
                resumable -> "上次这件事还没办完"
                canListen -> "点一下开始说话"
                voiceAvailable -> "点一下，说出您要办的事"
                else -> "点键盘上的话筒就能说话，也可以打字"
            }
            ElderVoiceCircle(
                caption = circleCaption,
                hint = circleHint,
                // A green circle means idle; orange means the microphone is open. The colour is the
                // one signal that survives not reading the caption.
                listening = listening || transcribing,
                busy = busy,
                icon = when {
                    circleMessage != null -> Icons.Default.Check
                    busy -> Icons.Default.Close
                    listening || transcribing -> Icons.Default.Mic
                    state.phase == TaskPhase.COMPLETED -> Icons.Default.Check
                    state.awaitingReview -> Icons.Default.Check
                    resumable -> Icons.AutoMirrored.Filled.KeyboardArrowRight
                    canListen || voiceAvailable -> Icons.Default.Mic
                    else -> Icons.Default.Edit
                },
                onClick = {
                    when {
                        circleMessage != null -> onDismissCircleMessage()
                        transcribing -> Unit
                        // A running task wins even while the microphone is open: a tap must pause it.
                        // Ending the conversation first would leave the task running under a button
                        // labelled "暂停办理".
                        busy -> onStop()
                        listening -> onListen()
                        state.phase == TaskPhase.COMPLETED -> onFinish()
                        state.awaitingReview -> onConfirmReviewed()
                        resumable -> onResumeTask()
                        canListen -> onListen()
                        voiceAvailable -> onVoice()
                        else -> typing = true
                    }
                },
            )

            Spacer(Modifier.height(Elder.gap))

            // A quiet fallback only when the page has room: no current task, no family message.
            // The person asked for this once; it should not take over the one-button home screen.

            // Cards appear only when the person actually has a decision to make. A family message
            // replaces the task card until it is acknowledged, but does not disturb the task itself.
            when {
                circleMessage != null -> ElderCard {
                    Text(
                        if (circleMessage.kind == "message") "家人留言" else "家人的回应",
                        fontSize = Elder.heading,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        if (circleMessage.from.isBlank()) "家人" else "来自 ${circleMessage.from}",
                        fontSize = Elder.hint,
                        color = Elder.inkSoft,
                    )
                    if (circleMessage.kind != "message" && circleMessage.title.isNotBlank()) {
                        Text(circleMessage.title, fontSize = Elder.body, fontWeight = FontWeight.SemiBold)
                    }
                    if (circleMessage.body.isNotBlank()) {
                        Row(verticalAlignment = Alignment.Top) {
                            SelectionContainer(modifier = Modifier.weight(1f)) {
                                Text(circleMessage.body, fontSize = Elder.body)
                            }
                            ReplayIcon(onReplay)
                        }
                    }
                    ElderPrimaryButton("知道了", onDismissCircleMessage)
                }

                state.phase == TaskPhase.CONFIRMING -> ElderCard {
                    Row(verticalAlignment = Alignment.Top) {
                        SelectionContainer(modifier = Modifier.weight(1f)) {
                            MarkdownText(state.message, Elder.body)
                        }
                        ReplayIcon(onReplay)
                    }
                    ElderPrimaryButton("确认", { onConfirm(true) })
                    ElderSecondaryButton("取消", { onConfirm(false) })
                }

                state.phase == TaskPhase.ASKING -> ElderCard {
                    Text(state.goal, fontSize = Elder.hint, color = Elder.inkSoft)
                    Row(verticalAlignment = Alignment.Top) {
                        SelectionContainer(modifier = Modifier.weight(1f)) {
                            MarkdownText(state.message, Elder.body)
                        }
                        ReplayIcon(onReplay)
                    }
                    OutlinedTextField(
                        value = answer,
                        onValueChange = onAnswerChange,
                        label = { Text("回答助手") },
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = Elder.body),
                    )
                    ElderPrimaryButton("回答", { onAnswer(answer) }, enabled = answer.isNotBlank())
                }

                state.awaitingReview -> ElderCard {
                    Text("结果请您看一眼", fontSize = Elder.heading, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.Top) {
                        SelectionContainer(modifier = Modifier.weight(1f)) {
                            MarkdownText(state.message, Elder.body)
                        }
                        ReplayIcon(onReplay)
                    }
                    ElderPrimaryButton("我确认办好了", onConfirmReviewed)
                    ElderSecondaryButton("还没办完，接着办", onResumeTask)
                    ElderSecondaryButton("结束这件事", onFinish)
                }

                state.phase == TaskPhase.NEEDS_PERSON ||
                    state.phase == TaskPhase.PAUSED ||
                    state.phase == TaskPhase.NEEDS_FAMILY ||
                    state.phase == TaskPhase.CANNOT -> ElderCard {
                    if (state.goal.isNotBlank()) {
                        Text("要办的事", fontSize = Elder.hint, color = Elder.inkSoft)
                        Text(state.goal, fontSize = Elder.body, fontWeight = FontWeight.SemiBold)
                    }
                    Row(verticalAlignment = Alignment.Top) {
                        SelectionContainer(modifier = Modifier.weight(1f)) {
                            MarkdownText(state.message, Elder.body)
                        }
                        ReplayIcon(onReplay)
                    }
                    ElderPrimaryButton(
                        if (state.phase == TaskPhase.NEEDS_PERSON || state.needsPersonStep) "我已操作，继续" else "接着办",
                        onResumeTask,
                    )
                    ElderSecondaryButton("结束这件事", onFinish)
                }

                state.phase == TaskPhase.COMPLETED -> ElderCard {
                    Row(verticalAlignment = Alignment.Top) {
                        SelectionContainer(modifier = Modifier.weight(1f)) {
                            MarkdownText(state.message, Elder.body)
                        }
                        ReplayIcon(onReplay)
                    }
                    if (state.awaitingSuccessConfirmation) {
                        ElderPrimaryButton("这次办成了，记住这个方法", onConfirmSuccess)
                        ElderSecondaryButton("知道了", onFinish)
                    } else {
                        ElderPrimaryButton("知道了", onFinish)
                    }
                    if (state.goal.isNotBlank()) {
                        // A quiet text link, not another full-width button: repeating a task is
                        // useful but should not compete with "知道了" / "记住这个方法".
                        TextButton(
                            onClick = { onQuickTask(state.goal) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("再办一次", fontSize = Elder.hint, color = Elder.inkSoft)
                        }
                    }
                }

                else -> Unit
            }

            if (circleMessage == null && !hasTask && request.isNotBlank()) {
                ElderCard {
                    Text("您说的是：", fontSize = Elder.hint, color = Elder.inkSoft)
                    Text(request, fontSize = Elder.body)
                    ElderPrimaryButton("就这么办", onStart)
                }
            }

            if (circleMessage == null && typing) {
                ElderCard {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                    OutlinedTextField(
                        value = request,
                        onValueChange = onRequest,
                        label = { Text("写下要办的事") },
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        minLines = 2,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = Elder.body),
                    )
                    ElderPrimaryButton("就这么办", onStart, enabled = request.isNotBlank())
                }
            }

            // Only when something is broken does the page ask for anything else.
            if (!accessEnabled) {
                Spacer(Modifier.height(Elder.gapSmall))
                ElderNotice("我现在看不见屏幕：无障碍服务没开。", Elder.problem) {
                    ElderSecondaryButton("开启屏幕协助", onAccessPermission)
                }
            } else if (!overlayReady) {
                Spacer(Modifier.height(Elder.gapSmall))
                ElderNotice("悬浮窗没开，办事时我看不到您点哪儿。", Elder.attention) {
                    ElderSecondaryButton("开启悬浮窗", onOverlayPermission)
                }
            }

                    }
                }
            }

            // The safety net, kept quiet but never removed: when the assistant cannot help, a person
            // is the answer.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                if (circleMessage == null && !typing && !hasTask) {
                    TextButton(onClick = { typing = true }) {
                        Text("打字", fontSize = Elder.hint, color = Elder.inkSoft)
                    }
                }
                // Two family options folded into one quiet entry: the home page is not a menu.
                TextButton(onClick = { familyOptions = true }) {
                    Text("找家人", fontSize = Elder.hint, color = Elder.inkSoft)
                }
            }
            if (familyOptions) {
                AlertDialog(
                    onDismissRequest = { familyOptions = false },
                    title = { Text("找家人", fontSize = Elder.heading, fontWeight = FontWeight.SemiBold) },
                    text = { Text("请家人来帮忙，还是直接打个电话？", fontSize = Elder.body) },
                    confirmButton = {
                        TextButton(onClick = { familyOptions = false; onFamily() }) {
                            Text("请家人帮忙", fontSize = Elder.body)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { familyOptions = false; onCall() }) {
                            Text("给家人打电话", fontSize = Elder.body)
                        }
                    },
                )
            }
        }
    }
}


