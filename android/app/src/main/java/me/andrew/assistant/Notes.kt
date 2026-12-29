package me.andrew.assistant

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** 쌓인 알림 하나. [title]은 보낸 사람이나 대화방, [text]는 남이 쓴 글이다. */
data class Note(val app: String, val title: String, val text: String, val at: LocalDateTime)

/**
 * 알림 접근. 휴대폰 설정에서 사용자가 직접 켠다. 알림이 와도 아무것도 하지 않고, 사용자가 물을 때만
 * 지금 떠 있는 알림을 읽는다 ([AndroidPhone.notes]). 어디에도 모아 두지 않고, 알림을 지우거나 답장하지 않는다.
 */
class NoteListener : NotificationListenerService() {
    override fun onListenerConnected() { live = this }
    override fun onListenerDisconnected() { live = null }
    override fun onDestroy() { live = null }

    /** 떠 있는 알림. 음악·내비처럼 계속 떠 있는 것, 묶음의 제목, 우리 앱의 알림은 뺀다. */
    fun notes(): List<Note> {
        val all = activeNotifications.orEmpty().filter { !it.isOngoing && it.packageName != packageName }
        val grouped = all.filter { !it.summary }.map { it.groupKey }.toSet()
        return all.filter { !it.summary || it.groupKey !in grouped }.mapNotNull(::note)
    }

    private val StatusBarNotification.summary get() = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0

    private fun note(s: StatusBarNotification): Note? {
        val e = s.notification.extras
        fun said(key: String) = e.getCharSequence(key)?.toString()?.trim().orEmpty()
        // 대화 알림이면 쌓인 말을 모두, 아니면 펼친 글
        @Suppress("DEPRECATION")
        val chat = Notification.MessagingStyle.Message.getMessagesFromBundleArray(e.getParcelableArray(Notification.EXTRA_MESSAGES)).mapNotNull { m ->
            m.text?.let { t -> listOfNotNull(m.senderPerson?.name, t).joinToString(": ") }
        }
        val text = chat.takeLast(5).joinToString("\n")
            .ifEmpty { e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n").orEmpty() }
            .ifEmpty { said(Notification.EXTRA_BIG_TEXT) }.ifEmpty { said(Notification.EXTRA_TEXT) }
        // 단체방 이름은 앱마다 다른 칸에 있다. 카카오톡은 subText에 두고 title에는 보낸 사람을 적는다.
        val room = if (s.notification.category == Notification.CATEGORY_MESSAGE) said(Notification.EXTRA_SUB_TEXT) else ""
        val title = said(Notification.EXTRA_CONVERSATION_TITLE).ifEmpty { listOf(room, said(Notification.EXTRA_TITLE)).filter { it.isNotEmpty() }.distinct().joinToString(" · ") }
        if (title.isEmpty() && text.isEmpty()) return null
        @Suppress("DEPRECATION")
        val info = e.getParcelable<ApplicationInfo>("android.appInfo")
        val app = runCatching { packageManager.getApplicationLabel(info ?: packageManager.getApplicationInfo(s.packageName, 0)).toString() }.getOrDefault(s.packageName)
        return Note(app, title, text, LocalDateTime.ofInstant(Instant.ofEpochMilli(s.postTime), ZoneId.systemDefault()))
    }

    companion object {
        @Volatile var live: NoteListener? = null
        fun name(context: Context) = ComponentName(context, NoteListener::class.java)
    }
}
