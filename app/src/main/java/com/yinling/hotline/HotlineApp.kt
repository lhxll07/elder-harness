package com.yinling.hotline

import android.app.Application
import android.content.Intent
import android.content.ComponentName
import android.content.ActivityNotFoundException
import android.provider.Settings
import com.yinling.core.SkillStore

class HotlineApp : Application() {
    lateinit var session: SessionController
        private set

    /** Speaks the assistant's lines aloud; see [Speaker] for why this is not optional. */
    val speaker: Speaker by lazy { Speaker(this) }

    /** Records one utterance for the server-side recogniser. */
    val recorder: VoiceRecorder by lazy { VoiceRecorder() }

    /** Reads/writes generated skills under files/skills/. */
    val skills: SkillStore by lazy { SkillStore(filesDir) }

    /** Short facts the person asked the assistant to remember across tasks. */
    val memories: MemoryStore by lazy { MemoryStore(this) }

    /** One shared judge for the daily peace check, used by the service and settings. */
    val peace: PeaceCheck by lazy { PeaceCheck(this) }

    override fun onCreate() {
        super.onCreate()
        LoopLog.attach(this)
        refreshSkills()
        session = SessionController(this)
        LoopLog.enabled = session.developerMode
    }

    /** Makes the current active files visible to the model's load_skill catalog. */
    fun refreshSkills() {
        SkillCatalog.generated = skills.activeSkills()
    }

    /** The system screen where a speech engine is installed or chosen. */
    fun openTextToSpeechSettings() {
        val direct = Intent("com.android.settings.TTS_SETTINGS")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(direct) }.onFailure {
            startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    fun openDisplaySettings() {
        startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun launchers() = packageManager.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0,
    ).filter { resolved ->
        val info = resolved.activityInfo
        // The catalog mirrors the launcher, not just what this app may start directly. Bank and
        // identity apps often declare a permission or a non-exported alias; dropping them here made
        // the model conclude the app was not installed. Launch failures are handled in openApp.
        info.enabled && info.applicationInfo.enabled
    }

    fun launchableApps(): List<String> = launchers().map {
        it.loadLabel(packageManager).toString()
    }.distinct().sorted()

    fun openApp(name: String): Boolean {
        val matches = launchers().filter { it.loadLabel(packageManager).toString() == name }
        if (matches.isEmpty()) return false
        for (match in matches) {
            val info = match.activityInfo
            // Try the package's own launch intent first; fall back to the resolved activity. A
            // non-exported entry point fails here, which is a tool error, not a missing app.
            val intents = listOfNotNull(
                packageManager.getLaunchIntentForPackage(info.packageName),
                Intent.makeMainActivity(ComponentName(info.packageName, info.name)),
            )
            for (intent in intents) {
                try {
                    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return true
                } catch (_: SecurityException) {
                } catch (_: ActivityNotFoundException) {
                }
            }
        }
        return false
    }
}
