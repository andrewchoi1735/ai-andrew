package me.andrew.assistant

import android.app.Notification
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 쌓인 알림 하나. [title]은 보낸 사람이나 대화방, [text]는 남이 쓴 글이다.
 * [id]는 답장할 수 있는 대화에만 있다. 답장은 [room]으로 가고, [group]이면 여럿이 본다.
 */
data class Note(val app: String, val title: String, val text: String, val at: LocalDateTime, val id: String = "", val room: String = "", val group: Boolean = false)

/**
 * 알림 접근. 휴대폰 설정에서 사용자가 직접 켠다. 알림이 와도 아무것도 하지 않고, 사용자가 물을 때만
 * 지금 떠 있는 알림을 읽는다 ([AndroidPhone.notes]). 어디에도 모아 두지 않고, 알림을 지우지 않는다.
 * 답장은 사용자가 승인 카드를 민 뒤에만 알림의 [답장] 칸으로 보낸다 ([reply]).
 */
class NoteListener : NotificationListenerService() {
    override fun onListenerConnected() { live = this }
    override fun onListenerDisconnected() { live = null }
    override fun onDestroy() { live = null }

    /** 떠 있는 알림. 음악·내비처럼 계속 떠 있는 것, 묶음의 제목, 우리 앱의 알림은 뺀다. */
    fun notes(): List<Note> = showing().mapNotNull(::note)

    private fun showing(): List<StatusBarNotification> {
        val all = activeNotifications.orEmpty().filter { !it.isOngoing && it.packageName != packageName }
        val grouped = all.filter { !it.summary }.map { it.groupKey }.toSet()
        return all.filter { !it.summary || it.groupKey !in grouped }
    }

    /** 알림의 글로 답하는 칸. 없는 앱도 있고, 워치용 단추에만 두는 앱도 있다. 메일은 여러 사람에게 갈 수 있어 뺀다. */
    private val StatusBarNotification.answer: Notification.Action? get() =
        if (notification.category == Notification.CATEGORY_EMAIL) null
        else (notification.actions.orEmpty().toList() + Notification.WearableExtender(notification).actions)
            .firstOrNull { a -> a.actionIntent != null && a.remoteInputs.orEmpty().any { it.allowFreeFormInput } }

    /**
     * [id]의 대화에 답장한다. id에는 대화방 이름이 들어 있어서, 그 사이 알림이 다른 방으로 바뀌었으면 찾지 못하고 예외가 난다.
     * 앱은 답장을 받으면 그 알림을 지우거나 고친다. 5초 안에 그러지 않으면 false (보냈는지 모른다).
     */
    suspend fun reply(id: String, text: String): Boolean {
        val s = showing().first { note(it)?.id == id }
        val a = s.answer!!
        val intent = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        RemoteInput.addResultsToIntent(a.remoteInputs, intent, Bundle().apply { a.remoteInputs.filter { it.allowFreeFormInput }.forEach { putCharSequence(it.resultKey, text) } })
        RemoteInput.setResultsSource(intent, RemoteInput.SOURCE_FREE_FORM_INPUT)
        a.actionIntent.send(this, 0, intent)
        // ponytail: 그 5초 안에 새 말이 와도 보낸 것으로 본다. 갈라 보려면 앱마다 다른 알림 모양을 알아야 한다.
        return withTimeoutOrNull(5_000) {
            while (activeNotifications.orEmpty().any { it.key == s.key && it.postTime == s.postTime }) delay(200)
            true
        } == true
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
        val sender = said(Notification.EXTRA_TITLE)
        val to = said(Notification.EXTRA_CONVERSATION_TITLE).ifEmpty { room }.ifEmpty { sender }
        val id = if (to.isEmpty() || s.answer == null) "" else Integer.toHexString("${s.key}|$to".hashCode())
        @Suppress("DEPRECATION")
        val info = e.getParcelable<ApplicationInfo>("android.appInfo")
        val app = runCatching { packageManager.getApplicationLabel(info ?: packageManager.getApplicationInfo(s.packageName, 0)).toString() }.getOrDefault(s.packageName)
        return Note(app, title, text, LocalDateTime.ofInstant(Instant.ofEpochMilli(s.postTime), ZoneId.systemDefault()),
            id, to, e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION) || to != sender)
    }

    companion object {
        @Volatile var live: NoteListener? = null
        fun name(context: Context) = ComponentName(context, NoteListener::class.java)
    }
}
