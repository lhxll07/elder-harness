package com.yinling.hotline

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yinling.core.SavedSession
import com.yinling.core.SkillStore
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val FAMILY_INTRO =
    "我是家里的助手。可以问我老人最近办过什么、现在的语音设置、哪些事没办完。\n\n" +
        "我只能查看和解释；改设置、管理方法这些下一步才放开。"

/**
 * 家人模式: a compact agent conversation for the family member, not the elder.
 *
 * Read-only for now. The phone's current settings and recent sessions are injected into the system
 * prompt so the assistant answers from facts; nothing here can change the phone.
 */
@Composable
fun FamilyModeScreen(session: SessionController, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val registry = remember(context, session) { session.familyPluginRegistry(context) }
    val system = remember(registry) { familySystem(registry) }
    val chat = remember { FamilyChat(session) }
    var turns by remember { mutableStateOf(listOf(FamilyTurn(false, FAMILY_INTRO))) }
    var draft by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val canSend = draft.isNotBlank() && !sending

    fun send(raw: String) {
        val question = raw.trim()
        if (question.isBlank() || sending) return
        draft = ""
        failure = null
        val conversation = turns + FamilyTurn(true, question)
        turns = conversation
        sending = true
        scope.launch {
            runCatching { chat.answer(system, conversation, registry) }
                .onSuccess { reply ->
                    turns = turns + FamilyTurn(false, reply.text, reply.calls.map { it.title })
                }
                .onFailure { error -> failure = error.message ?: "对话失败，请再试一次。" }
            sending = false
        }
    }

    LaunchedEffect(turns.size, sending) {
        if (turns.isNotEmpty()) listState.animateScrollToItem(turns.size - 1)
    }

    // Edge-to-edge: the window does not shrink for the keyboard, so the page pads by the IME inset
    // itself. The manifest sets adjustResize so the system never pans the whole window up (that is
    // what pushed the header under the status bar in the first attempt).
    Column(modifier = Modifier.fillMaxSize().background(Elder.surface).systemBarsPadding().imePadding()) {
        header(onBack)
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(Elder.line.copy(alpha = 0.5f)))
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Text(
                    "今天",
                    fontSize = 12.sp,
                    color = Elder.inkSoft,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            items(turns.size) { index -> FamilyMessage(turns[index]) }
            if (sending) {
                item { AssistantMessage("正在想…", tone = Elder.inkSoft) }
            }
            failure?.let { message ->
                item { AssistantMessage(message, tone = Elder.problem) }
            }
        }
        // The starter questions belong to the empty state just above the composer, not to the
        // scrolling transcript: as a transcript item they floated in the middle of a blank page.
        if (turns.size == 1) {
            Suggestions(::send)
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(Elder.line.copy(alpha = 0.5f)))
        inputBar(
            draft = draft,
            onDraft = { draft = it },
            canSend = canSend,
            onSend = { send(draft) },
        )
    }
}

@Composable
private fun header(onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回老人首页")
        }
        Column(modifier = Modifier.weight(1f)) {
            Text("家人模式", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Text("了解老人现在的状态", fontSize = 12.sp, color = Elder.inkSoft)
        }
        Surface(
            shape = RoundedCornerShape(50),
            color = Elder.brand.copy(alpha = 0.08f),
        ) {
            Text(
                "只能看",
                fontSize = 12.sp,
                color = Elder.brandDeep,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

/** One conversation turn: assistant on the left with an avatar, family on the right. */
@Composable
private fun FamilyMessage(turn: FamilyTurn) {
    if (turn.fromUser) {
        UserMessage(turn.text)
    } else {
        AssistantMessage(turn.text, tools = turn.tools)
    }
}

@Composable
private fun AssistantMessage(
    text: String,
    tone: Color = Elder.ink,
    tools: List<String> = emptyList(),
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Box(
            modifier = Modifier.size(30.dp).clip(CircleShape).background(Elder.brand),
            contentAlignment = Alignment.Center,
        ) {
            Text("银", fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .widthIn(max = 280.dp)
                .clip(bubbleShape(assistant = true))
                .background(Elder.card)
                .border(1.dp, Elder.line.copy(alpha = 0.45f), bubbleShape(assistant = true))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Column {
                if (tools.isNotEmpty()) {
                    // Plug-in transparency: the family can see which fact sources were used.
                    Text(
                        "查了：" + tools.distinct().joinToString("、"),
                        fontSize = 11.sp,
                        color = Elder.inkSoft,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                SelectionContainer {
                    // Same Markdown rendering as the elder home screen: the model's lists and bold
                    // text come out as formatting, not as raw asterisks. Parsed once per message,
                    // not on every keystroke in the composer.
                    val annotated = remember(text) { markdownAnnotated(text) }
                    Text(annotated, fontSize = 16.sp, lineHeight = 24.sp, color = tone)
                }
            }
        }
    }
}

@Composable
private fun UserMessage(text: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Box(
            modifier = Modifier
                .widthIn(max = 280.dp)
                .clip(bubbleShape(assistant = false))
                .background(Elder.brand)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            SelectionContainer {
                Text(text, fontSize = 16.sp, lineHeight = 24.sp, color = Color.White)
            }
        }
    }
}

private fun bubbleShape(assistant: Boolean): RoundedCornerShape = if (assistant) {
    RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp)
} else {
    RoundedCornerShape(topStart = 18.dp, topEnd = 6.dp, bottomEnd = 18.dp, bottomStart = 18.dp)
}

@Composable
private fun Suggestions(onPick: (String) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("试着问问", fontSize = 12.sp, color = Elder.inkSoft, modifier = Modifier.padding(start = 4.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SuggestionPill("老人现在在干嘛？") { onPick("老人现在在干嘛？") }
            SuggestionPill("老人记住了什么？") { onPick("老人记住了什么？") }
            SuggestionPill("上次办得怎么样？") { onPick("上次办得怎么样？") }
        }
    }
}

@Composable
private fun SuggestionPill(text: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = Elder.card,
        border = BorderStroke(1.dp, Elder.line),
    ) {
        Text(
            text,
            fontSize = 13.sp,
            color = Elder.brandDeep,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun inputBar(
    draft: String,
    onDraft: (String) -> Unit,
    canSend: Boolean,
    onSend: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = onDraft,
            modifier = Modifier.weight(1f),
            placeholder = { Text("问助手…", fontSize = 15.sp, color = Elder.inkSoft) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp),
            maxLines = 4,
            shape = RoundedCornerShape(22.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Elder.brand,
                unfocusedBorderColor = Elder.line,
                focusedContainerColor = Elder.card,
                unfocusedContainerColor = Elder.card,
                cursorColor = Elder.brand,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onSend() }),
        )
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .padding(bottom = 4.dp)
                .size(44.dp)
                .clip(CircleShape)
                .background(if (canSend) Elder.brand else Elder.line)
                .clickable(enabled = canSend, onClick = onSend),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_send),
                contentDescription = "发送",
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * Who the assistant is and what it may do.
 *
 * Facts are not pasted into the prompt: read_settings / list_recent_tasks / list_skills provide them
 * on demand, so the prompt cannot drift from the phone's real state.
 */
private fun familySystem(registry: FamilyToolRegistry): String {
    val today = SimpleDateFormat("yyyy年M月d日 EEEE", Locale.CHINA).format(Date())
    val plugins = registry.plugins.joinToString("\n") { plugin ->
        "- ${plugin.name}：${plugin.description}"
    }
    return """
        你是「银龄智办」的家人助手，只和家里人说话。老人手机上的助手负责办事，你负责解释和回答问题；你不能改设置、不能操作手机。
        回答要求：简短、直接、说人话，用中文；不知道就说不知道，不要编造。
        排版：可以使用 Markdown。要点用列表（每行以「- 」开头），关键词用 **加粗** 强调；不要用表格和代码块。
        你可以调用这些只读插件：
        $plugins
        回答事实性问题前必须先调用对应插件，不要凭印象猜；插件返回什么就说什么。
        今天是 $today。
        如果家人想改设置或添加技巧，告诉家人去「设置」里操作，或说明这部分下一步才开放。
    """.trimIndent()
}
