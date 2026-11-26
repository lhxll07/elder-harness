package com.yinling.hotline.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yinling.hotline.Elder
import com.yinling.hotline.ElderSecondaryButton
import com.yinling.hotline.SessionController

private enum class SettingsDestination(val title: String) {
    OVERVIEW("家人设置"), FAMILY("家人与求助"), DEVICE("语音与后台运行"),
    MODEL("模型与隐私"), SKILLS("办事方法审核"), DEVELOPER("高级调试"),
}

@Composable
fun SettingsScreen(session: SessionController, refreshKey: Int, onBack: () -> Unit, onExit: () -> Unit) {
    var destinationName by rememberSaveable { mutableStateOf(SettingsDestination.OVERVIEW.name) }
    val destination = SettingsDestination.valueOf(destinationName)
    val goBack = {
        if (destination == SettingsDestination.OVERVIEW) onBack()
        else destinationName = SettingsDestination.OVERVIEW.name
    }
    BackHandler(onBack = goBack)
    // targetSdk 35 draws edge-to-edge; without this the back row sits under the notification bar.
    Column(modifier = Modifier.fillMaxSize().background(Elder.surface).systemBarsPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = goBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (destination == SettingsDestination.OVERVIEW) "返回老人首页" else "返回设置总览")
            }
            Text(destination.title, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        // A hairline under the title: the same header rule the floating panel uses.
        Spacer(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Elder.line.copy(alpha = 0.5f)),
        )
        key(destination) {
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (destination) {
                    SettingsDestination.OVERVIEW -> SettingsOverview(session, onExit) { destinationName = it.name }
                    SettingsDestination.FAMILY -> FamilySettings(session)
                    SettingsDestination.DEVICE -> DeviceSettings(session, refreshKey)
                    SettingsDestination.MODEL -> ModelSettings(session)
                    SettingsDestination.SKILLS -> SkillSettings()
                    SettingsDestination.DEVELOPER -> DeveloperSettings(session)
                }
            }
        }
    }
}

@Composable
private fun SettingsOverview(
    session: SessionController,
    onExit: () -> Unit,
    onSelect: (SettingsDestination) -> Unit,
) {
    Text("给家人用：老人看简单首页，这里改设置。联系人和模型单独保存；大多数开关改完立即生效。", fontSize = 15.sp, color = Elder.inkSoft)
    if (session.autoConfirm || session.developerMode) {
        SettingsSection("这台手机仍处于调试状态") {
            Text("自动确认或详细日志已开启。交给老人前，请进入高级调试关闭。", color = Elder.attention, fontSize = 15.sp)
        }
    }
    SettingsEntry(SettingsDestination.FAMILY, if (session.server.isConfigured()) "已连接家人圈 · 管理邀请和求助联系人" else "设置谁可以收到求助、求助时打给谁", onSelect)
    SettingsEntry(SettingsDestination.DEVICE, "语音、屏幕协助、后台运行与每日平安确认", onSelect)
    SettingsEntry(SettingsDestination.MODEL, "智能服务、访问密钥与截图授权", onSelect)
    SettingsEntry(SettingsDestination.SKILLS, "老人学会的办事方法：查看、采用或恢复", onSelect)
    MemorySection(session)
    PluginSection(session)
    SettingsEntry(SettingsDestination.DEVELOPER, "日志与演示自动确认分开控制", onSelect)
    Text("家人网页只协作处理求助，不提供远程控制；联系状态也不是健康监测。", fontSize = 14.sp, color = Elder.inkSoft)
    ExitSection(onExit)
}

/**
 * 一切皆插件: the list of plugins 家人模式 can use, straight from the registry.
 *
 * Read-only today; the list is generated from the same plugins the chat calls, so a new plugin
 * shows up here without touching this page.
 */
@Composable
private fun PluginSection(session: SessionController) {
    val context = LocalContext.current
    val plugins = remember(session) { session.familyPluginRegistry(context).plugins }
    SettingsSection(
        title = "家人模式能做的事",
        description = "聊天时，助手会按需查看这些信息。全部只能看，不能改手机；每一项是一个只读插件，加新能力只需加一个插件。",
    ) {
        plugins.forEach { plugin ->
            Text(
                "${plugin.title}（${plugin.name}）",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(plugin.description, fontSize = 14.sp, color = Elder.inkSoft)
        }
    }
}

/**
 * What the assistant has been asked to remember across tasks.
 *
 * Family-side control matters here: the elder asked for these facts, but the family must be able to
 * see and remove them without going through the model.
 */
@Composable
private fun MemorySection(session: SessionController) {
    var refresh by remember { mutableStateOf(0) }
    val facts = remember(refresh) { session.memoryFacts() }
    SettingsSection(
        title = "长期记忆",
        description = "老人对助手说“记住…”时保存的内容，会作为背景提供给之后的每一次任务；与当前页面冲突时以页面为准。",
    ) {
        if (facts.isEmpty()) {
            Text("还没有记住任何事。", fontSize = 15.sp, color = Elder.inkSoft)
        } else {
            facts.forEach { fact ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(fact, modifier = Modifier.weight(1f), fontSize = 15.sp)
                    TextButton(onClick = { session.forgetMemory(fact); refresh++ }) {
                        Text("忘掉", fontSize = 14.sp)
                    }
                }
            }
            TextButton(onClick = { session.forgetMemory(); refresh++ }) {
                Text("全部清空", fontSize = 14.sp)
            }
        }
    }
}

/**
 * The explicit exit the guardian design needs.
 *
 * The foreground service deliberately survives the task being swiped away, so the elder keeps the
 * help channel. That is the right default, but it must not be a trap: this is the way out, and it
 * says plainly what stops.
 */
@Composable
private fun ExitSection(onExit: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    SettingsSection(
        title = "退出银龄智办",
        description = "退出后，小窗口、语音、每日平安确认和求助都会停止，直到您再次打开应用。从最近任务里划掉不会退出，这是为了避免误触把守护关掉。",
    ) {
        ElderSecondaryButton("退出应用", onClick = { confirming = true })
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("确定退出？") },
            text = { Text("退出后，老人手机上的守护和求助会停止，直到再次打开应用。") },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onExit()
                }) { Text("退出") }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text("留下") }
            },
        )
    }
}

@Composable
private fun SettingsEntry(destination: SettingsDestination, description: String, onSelect: (SettingsDestination) -> Unit) {
    SettingsSection(destination.title, modifier = Modifier.clickable(role = Role.Button, onClickLabel = "打开${destination.title}") { onSelect(destination) }) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(description, modifier = Modifier.weight(1f), fontSize = 15.sp, color = Elder.inkSoft)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Elder.brand)
        }
    }
}
