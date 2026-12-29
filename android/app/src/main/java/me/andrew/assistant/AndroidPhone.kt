package me.andrew.assistant

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.CALL_PHONE
import android.Manifest.permission.READ_CALENDAR
import android.Manifest.permission.READ_CALL_LOG
import android.Manifest.permission.READ_CONTACTS
import android.Manifest.permission.READ_SMS
import android.Manifest.permission.SEND_SMS
import android.Manifest.permission.WRITE_CALENDAR
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.location.Geocoder
import android.location.LocationManager
import android.provider.AlarmClock
import android.health.connect.AggregateRecordsRequest
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.HealthPermissions
import android.health.connect.LocalTimeRangeFilter
import android.health.connect.ReadRecordsRequestUsingFilters
import android.health.connect.TimeInstantRangeFilter
import android.health.connect.datatypes.ExerciseSessionRecord
import android.health.connect.datatypes.ExerciseSessionType
import android.health.connect.datatypes.HeartRateRecord
import android.health.connect.datatypes.SleepSessionRecord
import android.health.connect.datatypes.StepsRecord
import android.os.OutcomeReceiver
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract.CommonDataKinds.Phone as Phones
import android.provider.ContactsContract.PhoneLookup
import android.provider.Telephony
import android.telephony.PhoneNumberUtils
import android.telephony.SmsManager
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** 실제 휴대폰. 권한은 그 일을 처음 하려는 순간에 [permit]으로 묻는다 (P4). */
class AndroidPhone(
    private val context: Context,
    /** 지금 쓰는 모델 서버 주소. 맥 조종은 같은 맥의 8081 포트로 간다 (docs/mac.md). */
    private val server: () -> String = { "" },
    /** 권한을 확인하고 없으면 사용자에게 묻는다. 모두 허용되면 true. */
    private val permit: suspend (Array<String>) -> Boolean,
) : Phone {
    private val resolver get() = context.contentResolver
    private val zone get() = ZoneId.systemDefault()

    private suspend fun need(vararg permissions: String) {
        if (!permit(arrayOf(*permissions))) throw Denied()
    }

    /** 사용자 본인의 캘린더: 계정의 기본 캘린더이거나 계정 주인이 소유한 것. 팀·공휴일·남이 공유한 캘린더는 뺀다. */
    private fun mine(): Map<Long, Pair<String, String>> {
        val found = mutableMapOf<Long, Pair<String, String>>()
        resolver.query(
            Calendars.CONTENT_URI,
            arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_TYPE, Calendars.IS_PRIMARY, Calendars.OWNER_ACCOUNT, Calendars.ACCOUNT_NAME),
            "${Calendars.VISIBLE} = 1", null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val primary = c.getInt(3) == 1 || c.getString(4) == c.getString(5)
                if (primary) found[c.getLong(0)] = (c.getString(1) ?: "") to (c.getString(2) ?: "")
            }
        }
        return found
    }

    override suspend fun events(from: LocalDateTime, to: LocalDateTime): List<Event> {
        need(READ_CALENDAR)
        return withContext(Dispatchers.IO) {
            val calendars = mine()
            val uri = Instances.CONTENT_URI.buildUpon().also {
                ContentUris.appendId(it, from.atZone(zone).toInstant().toEpochMilli())
                ContentUris.appendId(it, to.atZone(zone).toInstant().toEpochMilli())
            }.build()
            val events = mutableListOf<Event>()
            resolver.query(
                uri,
                arrayOf(Instances.TITLE, Instances.BEGIN, Instances.END, Instances.EVENT_LOCATION, Instances.ALL_DAY, Instances.CALENDAR_ID, Instances.EVENT_ID),
                // 취소된 일정과 거절한 초대는 뺀다.
                // 상태가 비어 있는 일정(NULL)도 읽는다: NULL != 2는 참이 아니라 빠진다. 삼성이 아닌 휴대폰의 기본 캘린더는 우리 앱이 넣은 일정도 상태를 비워 둔다 (에뮬레이터에서 확인)
                "IFNULL(${Instances.STATUS}, -1) != ${Events.STATUS_CANCELED} AND IFNULL(${Instances.SELF_ATTENDEE_STATUS}, -1) != ${Attendees.ATTENDEE_STATUS_DECLINED}",
                null, "${Instances.BEGIN} ASC",
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getLong(5) !in calendars) continue
                    val allDay = c.getInt(4) == 1
                    // 종일 일정은 UTC 자정으로 저장돼 있다. 현지 시각으로 바꾸면 날짜가 밀리므로 UTC로 읽는다.
                    val at = if (allDay) ZoneOffset.UTC else zone
                    val start = LocalDateTime.ofInstant(Instant.ofEpochMilli(c.getLong(1)), at)
                    val end = LocalDateTime.ofInstant(Instant.ofEpochMilli(c.getLong(2)), at)
                    // 종일 일정은 UTC 기준이라 한국에서는 전날 것이 기간에 걸려 온다. 날짜로 다시 거른다.
                    if (allDay && (!end.isAfter(from.toLocalDate().atStartOfDay()) || !start.isBefore(to))) continue
                    events += Event(c.getString(0) ?: "", start, if (allDay) end.minusDays(1) else end, c.getString(3) ?: "", allDay, c.getLong(6))
                }
            }
            events
        }
    }

    override suspend fun addEvent(event: Event, private: Boolean): Pair<Long, String>? {
        need(READ_CALENDAR, WRITE_CALENDAR)
        return withContext(Dispatchers.IO) {
            // 본인 캘린더 가운데 구글 계정의 것을 먼저 고른다.
            val (calendarId, info) = mine().entries.sortedByDescending { it.value.second == "com.google" }.firstOrNull()?.toPair()
                ?: return@withContext null
            val values = fields(event).apply {
                put(Events.CALENDAR_ID, calendarId)
                if (private) put(Events.ACCESS_LEVEL, Events.ACCESS_PRIVATE)
            }
            val uri = resolver.insert(Events.CONTENT_URI, values) ?: return@withContext null
            ContentUris.parseId(uri) to info.first
        }
    }

    override suspend fun deleteEvent(id: Long) {
        need(WRITE_CALENDAR)
        withContext(Dispatchers.IO) { resolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, id), null, null) }
    }

    /** 제목, 장소, 시각. 안드로이드는 종일 일정을 UTC 자정으로 저장하고, 끝은 마지막 날의 다음 날 0시다. */
    private fun fields(event: Event) = ContentValues().apply {
        put(Events.TITLE, event.title)
        put(Events.EVENT_LOCATION, event.place)
        if (event.allDay) {
            fun utcMidnight(t: LocalDateTime) = t.toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
            put(Events.ALL_DAY, 1)
            put(Events.DTSTART, utcMidnight(event.start))
            put(Events.DTEND, utcMidnight(event.end.plusDays(1)))
            put(Events.EVENT_TIMEZONE, "UTC")
        } else {
            put(Events.ALL_DAY, 0)
            put(Events.DTSTART, event.start.atZone(zone).toInstant().toEpochMilli())
            put(Events.DTEND, event.end.atZone(zone).toInstant().toEpochMilli())
            put(Events.EVENT_TIMEZONE, zone.id)
        }
    }

    /** 되돌리기에 쓸 일정의 지금 값. 반복 일정(고치면 모든 회차가 바뀐다)이거나 본인 캘린더의 것이 아니면 null. */
    private fun row(id: Long): ContentValues? {
        val keep = arrayOf(
            Events.CALENDAR_ID, Events.TITLE, Events.EVENT_LOCATION, Events.DESCRIPTION, Events.DTSTART, Events.DTEND,
            Events.EVENT_TIMEZONE, Events.ALL_DAY, Events.ACCESS_LEVEL, Events.AVAILABILITY,
        )
        resolver.query(ContentUris.withAppendedId(Events.CONTENT_URI, id), keep + arrayOf(Events.RRULE, Events.ORIGINAL_ID), null, null, null)?.use { c ->
            if (!c.moveToFirst() || !c.getString(keep.size).isNullOrEmpty() || !c.isNull(keep.size + 1) || c.getLong(0) !in mine()) return null
            return ContentValues().apply {
                keep.forEachIndexed { i, k ->
                    when (c.getType(i)) {
                        android.database.Cursor.FIELD_TYPE_INTEGER -> put(k, c.getLong(i))
                        android.database.Cursor.FIELD_TYPE_STRING -> put(k, c.getString(i))
                        else -> putNull(k)
                    }
                }
            }
        }
        return null
    }

    override suspend fun updateEvent(id: Long, event: Event): (suspend () -> Unit)? {
        need(READ_CALENDAR, WRITE_CALENDAR)
        return withContext(Dispatchers.IO) {
            val old = row(id) ?: return@withContext null
            val uri = ContentUris.withAppendedId(Events.CONTENT_URI, id)
            resolver.update(uri, fields(event), null, null)
            val undo: suspend () -> Unit = {
                withContext(Dispatchers.IO) { resolver.update(uri, ContentValues(old).apply { remove(Events.CALENDAR_ID) }, null, null) }
            }
            undo
        }
    }

    override suspend fun removeEvent(id: Long): (suspend () -> Unit)? {
        need(READ_CALENDAR, WRITE_CALENDAR)
        return withContext(Dispatchers.IO) {
            val old = row(id) ?: return@withContext null
            resolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, id), null, null)
            // ponytail: 되돌리면 같은 내용의 새 일정으로 넣는다. 알림(리마인더)과 참석자는 돌아오지 않는다.
            val undo: suspend () -> Unit = { withContext(Dispatchers.IO) { resolver.insert(Events.CONTENT_URI, old) } }
            undo
        }
    }

    override suspend fun contacts(query: String): List<Contact> {
        need(READ_CONTACTS)
        return withContext(Dispatchers.IO) {
            val found = linkedMapOf<String, MutableList<String>>()
            resolver.query(
                Phones.CONTENT_URI, arrayOf(Phones.DISPLAY_NAME, Phones.NUMBER),
                "${Phones.DISPLAY_NAME} LIKE ?", arrayOf("%$query%"), "${Phones.DISPLAY_NAME} ASC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val number = phoneNumber(c.getString(1) ?: "") ?: continue
                    val numbers = found.getOrPut(c.getString(0) ?: "") { mutableListOf() }
                    if (numbers.none { PhoneNumberUtils.areSamePhoneNumber(it, number, "KR") }) numbers += number
                }
            }
            found.map { (name, numbers) -> Contact(name, numbers) }
        }
    }

    override suspend fun nameOf(number: String): String? {
        need(READ_CONTACTS)
        return withContext(Dispatchers.IO) { lookup(number) }
    }

    private fun local(millis: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone)

    override suspend fun calls(limit: Int): List<Call> {
        need(READ_CALL_LOG)
        return withContext(Dispatchers.IO) {
            val calls = mutableListOf<Call>()
            resolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
                null, null, "${CallLog.Calls.DATE} DESC",
            )?.use { c ->
                while (calls.size < limit && c.moveToNext()) {
                    val kind = when (c.getInt(2)) {
                        CallLog.Calls.INCOMING_TYPE -> "받음"
                        CallLog.Calls.OUTGOING_TYPE -> "건 전화"
                        CallLog.Calls.MISSED_TYPE -> "부재중"
                        CallLog.Calls.REJECTED_TYPE, CallLog.Calls.BLOCKED_TYPE -> "거절"
                        else -> "기타"
                    }
                    calls += Call(c.getString(0) ?: "", c.getString(1) ?: "", kind, local(c.getLong(3)), c.getLong(4))
                }
            }
            calls
        }
    }

    override suspend fun messages(number: String?, limit: Int): List<Sms> {
        need(READ_SMS, READ_CONTACTS)
        return withContext(Dispatchers.IO) {
            val messages = mutableListOf<Sms>()
            val names = mutableMapOf<String, String>()
            resolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE),
                null, null, "${Telephony.Sms.DATE} DESC",
            )?.use { c ->
                // ponytail: 번호로 거를 때는 최근 500개 안에서만 찾는다. 더 오래된 대화가 필요해지면 ADDRESS로 쿼리한다.
                var seen = 0
                while (messages.size < limit && seen++ < 500 && c.moveToNext()) {
                    val address = c.getString(0) ?: ""
                    if (number != null && !PhoneNumberUtils.areSamePhoneNumber(address, number, "KR")) continue
                    val name = names.getOrPut(address) { lookup(address) ?: "" }
                    messages += Sms(name, address, c.getInt(3) == Telephony.Sms.MESSAGE_TYPE_SENT, local(c.getLong(2)), c.getString(1) ?: "")
                }
            }
            messages
        }
    }

    override suspend fun notes(): List<Note> {
        val me = NoteListener.name(context)
        if (!context.getSystemService(android.app.NotificationManager::class.java).isNotificationListenerAccessGranted(me)) throw Denied()
        if (NoteListener.live == null) android.service.notification.NotificationListenerService.requestRebind(me)
        // 방금 켰거나 앱을 새로 깔았으면 휴대폰이 이어 줄 때까지 잠깐 기다린다
        return kotlinx.coroutines.withTimeout(5_000) {
            while (NoteListener.live == null) kotlinx.coroutines.delay(100)
            withContext(Dispatchers.IO) { NoteListener.live?.notes().orEmpty() }
        }
    }

    override suspend fun appTime(first: LocalDate, last: LocalDate): List<AppTime> = withContext(Dispatchers.IO) {
        val ops = context.getSystemService(android.app.AppOpsManager::class.java)
        if (ops.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName) != android.app.AppOpsManager.MODE_ALLOWED) throw Denied()
        fun ms(d: LocalDate) = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val now = System.currentTimeMillis()
        // 자정을 넘겨 쓰던 앱도 세려고 6시간 앞부터 읽는다
        val log = context.getSystemService(android.app.usage.UsageStatsManager::class.java).queryEvents(ms(first) - 6 * 3_600_000, now)
        val events = mutableListOf<Use>()
        val paused = mutableSetOf<Pair<String, String>>()
        val e = android.app.usage.UsageEvents.Event()
        while (log != null && log.getNextEvent(e)) when (e.eventType) {
            android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED -> events += Use(e.timeStamp, e.packageName, e.className.orEmpty(), true)
            android.app.usage.UsageEvents.Event.ACTIVITY_PAUSED -> {
                events += Use(e.timeStamp, e.packageName, e.className.orEmpty(), false)
                paused += e.packageName to e.className.orEmpty()
            }
            // 물러난 뒤의 닫힘은 이미 셌다. 그 사이 같은 화면이 새로 떴으면 그것을 끝내면 안 된다. 물러났다는 기록 없이 닫혔을 때(앱이 죽음)만 쓴다
            android.app.usage.UsageEvents.Event.ACTIVITY_STOPPED -> if (!paused.remove(e.packageName to e.className.orEmpty())) events += Use(e.timeStamp, e.packageName, e.className.orEmpty(), false)
            android.app.usage.UsageEvents.Event.SCREEN_INTERACTIVE -> events += Use(e.timeStamp, "", "", true)
            android.app.usage.UsageEvents.Event.SCREEN_NON_INTERACTIVE, android.app.usage.UsageEvents.Event.DEVICE_SHUTDOWN -> events += Use(e.timeStamp, "", "", false)
        }
        val pm = context.packageManager
        // 지금 쓰는 홈 화면 하나만. 홈이 될 수 있는 앱을 모두 빼면 비상용 홈이 든 설정 앱까지 빠진다
        val home = pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        // 앱 목록에 없는 것(권한 창, 전화 화면)과 홈 화면은 앱을 쓴 시간이 아니다
        val names = events.map { it.app }.distinct().filter { it.isNotEmpty() && it != home && pm.getLaunchIntentForPackage(it) != null }
            .associateWith { runCatching { pm.getApplicationLabel(pm.getApplicationInfo(it, 0)).toString() }.getOrDefault(it) }
        generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }.map { useTime(events, names, it, ms(it), minOf(ms(it.plusDays(1)), now)) }.toList()
    }

    override fun openUseAccess() {
        val list = Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // 우리 앱 줄을 바로 연다. 안 되는 휴대폰이면 목록을.
        runCatching { context.startActivity(Intent(list).setData(Uri.parse("package:${context.packageName}"))) }.onFailure { context.startActivity(list) }
    }

    override fun chat(id: String) = NoteListener.live?.notes()?.find { it.id.isNotEmpty() && it.id == id }

    override suspend fun reply(id: String, text: String): Boolean = withContext(Dispatchers.IO) { NoteListener.live!!.reply(id, text) }

    override fun openNoteAccess() = context.startActivity(
        Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, NoteListener.name(context).flattenToString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    private fun lookup(number: String): String? = runCatching {
        resolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)), arrayOf(PhoneLookup.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    /** 나눈 조각마다 통신사에 넘어간 결과를 기다린다. 하나라도 실패하면 예외를 던져 게이트가 "실행하지 못했다"고 알린다 (보냈다고 거짓말하지 않게). */
    override suspend fun sendSms(number: String, text: String) {
        need(SEND_SMS)
        val sms = context.getSystemService(SmsManager::class.java)
        val parts = sms.divideMessage(text)
        val action = "${context.packageName}.SMS_SENT.${System.nanoTime()}"
        val results = kotlinx.coroutines.channels.Channel<Int>(parts.size)
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { results.trySend(resultCode) }
        }
        context.registerReceiver(receiver, android.content.IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        try {
            val sent = ArrayList(parts.indices.map {
                android.app.PendingIntent.getBroadcast(context, it, Intent(action).setPackage(context.packageName),
                    android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_ONE_SHOT)
            })
            sms.sendMultipartTextMessage(number, null, parts, sent, null)
            // ponytail: 30초 안에 결과가 안 오면 맡긴 것으로 본다. 실패라고 하면 사용자가 다시 보내 두 번 갈 수 있다.
            kotlinx.coroutines.withTimeoutOrNull(30_000) {
                repeat(parts.size) { if (results.receive() != android.app.Activity.RESULT_OK) throw IllegalStateException("문자 전송 실패") }
            }
        } finally {
            context.unregisterReceiver(receiver)
        }
    }

    override suspend fun call(number: String) {
        need(CALL_PHONE)
        context.startActivity(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // 건강: 안드로이드에 들어 있는 Health Connect. 삼성 헬스가 여기에 걸음, 수면, 심박, 운동을 남긴다. 라이브러리 없이 플랫폼 API로 읽는다.
    private val hc get() = context.getSystemService(HealthConnectManager::class.java)

    /** Health Connect의 콜백 API를 suspend로. */
    private suspend fun <T> hc(call: (java.util.concurrent.Executor, OutcomeReceiver<T, HealthConnectException>) -> Unit): T =
        suspendCancellableCoroutine { k ->
            call({ it.run() }, object : OutcomeReceiver<T, HealthConnectException> {
                override fun onResult(result: T) = k.resume(result)
                override fun onError(error: HealthConnectException) = k.resumeWithException(error)
            })
        }

    override suspend fun health(day: LocalDate): Health {
        need(HealthPermissions.READ_STEPS, HealthPermissions.READ_SLEEP, HealthPermissions.READ_HEART_RATE, HealthPermissions.READ_EXERCISE)
        val wholeDay = LocalTimeRangeFilter.Builder().setStartTime(day.atStartOfDay()).setEndTime(day.plusDays(1).atStartOfDay()).build()
        // 걸음과 심박은 합계를 Health Connect에 맡긴다. 휴대폰과 워치가 함께 센 걸음도 겹치지 않게 합쳐 준다.
        val totals = hc { e, r ->
            hc.aggregate(
                AggregateRecordsRequest.Builder<Long>(wholeDay)
                    .addAggregationType(StepsRecord.STEPS_COUNT_TOTAL)
                    .addAggregationType(HeartRateRecord.BPM_AVG)
                    .addAggregationType(HeartRateRecord.BPM_MIN)
                    .addAggregationType(HeartRateRecord.BPM_MAX)
                    .build(),
                e, r,
            )
        }
        val avg = totals.get(HeartRateRecord.BPM_AVG)
        val heart = if (avg == null) null else Heart(avg, totals.get(HeartRateRecord.BPM_MIN) ?: avg, totals.get(HeartRateRecord.BPM_MAX) ?: avg)

        // 그날 아침에 깬 잠: 전날 정오부터 그날 끝까지 찾아, 그날 끝난 것 가운데 가장 긴 것. 낮잠은 뺀다.
        fun local(t: Instant) = LocalDateTime.ofInstant(t, zone)
        val sleeps = hc { e, r ->
            hc.readRecords(
                ReadRecordsRequestUsingFilters.Builder(SleepSessionRecord::class.java)
                    .setTimeRangeFilter(
                        TimeInstantRangeFilter.Builder()
                            .setStartTime(day.minusDays(1).atTime(12, 0).atZone(zone).toInstant())
                            .setEndTime(day.plusDays(1).atStartOfDay(zone).toInstant()).build(),
                    ).setPageSize(50).build(),
                e, r,
            )
        }.records.filter { local(it.endTime).toLocalDate() == day }
        val sleep = sleeps.maxByOrNull { it.endTime.toEpochMilli() - it.startTime.toEpochMilli() }?.let { s ->
            fun minutes(vararg types: Int) = s.stages.filter { it.type in types }.sumOf { java.time.Duration.between(it.startTime, it.endTime).toMinutes() }
            val awake = minutes(SleepSessionRecord.StageType.STAGE_TYPE_AWAKE, SleepSessionRecord.StageType.STAGE_TYPE_AWAKE_IN_BED, SleepSessionRecord.StageType.STAGE_TYPE_AWAKE_OUT_OF_BED)
            val total = java.time.Duration.between(s.startTime, s.endTime).toMinutes()
            Sleep(
                local(s.startTime), local(s.endTime), total - awake,
                deep = minutes(SleepSessionRecord.StageType.STAGE_TYPE_SLEEPING_DEEP),
                rem = minutes(SleepSessionRecord.StageType.STAGE_TYPE_SLEEPING_REM),
                light = minutes(SleepSessionRecord.StageType.STAGE_TYPE_SLEEPING_LIGHT, SleepSessionRecord.StageType.STAGE_TYPE_SLEEPING),
                awake = awake,
            )
        }

        val workouts = hc { e, r ->
            hc.readRecords(ReadRecordsRequestUsingFilters.Builder(ExerciseSessionRecord::class.java).setTimeRangeFilter(wholeDay).setPageSize(50).build(), e, r)
        }.records.sortedBy { it.startTime }.map {
            Workout(it.title?.toString()?.takeIf { t -> t.isNotBlank() } ?: exerciseName(it.exerciseType), java.time.Duration.between(it.startTime, it.endTime).toMinutes())
        }
        return Health(day, totals.get(StepsRecord.STEPS_COUNT_TOTAL), sleep, heart, workouts)
    }

    // ponytail: 자주 하는 운동만 이름을 붙인다. 나머지는 "운동". 필요해지면 ExerciseSessionType을 더 옮긴다.
    private fun exerciseName(type: Int) = when (type) {
        ExerciseSessionType.EXERCISE_SESSION_TYPE_WALKING -> "걷기"
        ExerciseSessionType.EXERCISE_SESSION_TYPE_RUNNING, ExerciseSessionType.EXERCISE_SESSION_TYPE_RUNNING_TREADMILL -> "달리기"
        ExerciseSessionType.EXERCISE_SESSION_TYPE_BIKING, ExerciseSessionType.EXERCISE_SESSION_TYPE_BIKING_STATIONARY -> "자전거"
        ExerciseSessionType.EXERCISE_SESSION_TYPE_HIKING -> "등산"
        ExerciseSessionType.EXERCISE_SESSION_TYPE_SWIMMING_POOL, ExerciseSessionType.EXERCISE_SESSION_TYPE_SWIMMING_OPEN_WATER -> "수영"
        ExerciseSessionType.EXERCISE_SESSION_TYPE_STRENGTH_TRAINING, ExerciseSessionType.EXERCISE_SESSION_TYPE_WEIGHTLIFTING -> "근력 운동"
        ExerciseSessionType.EXERCISE_SESSION_TYPE_YOGA -> "요가"
        ExerciseSessionType.EXERCISE_SESSION_TYPE_PILATES -> "필라테스"
        else -> "운동"
    }

    // 알람과 타이머: 휴대폰 시계 앱에 맡긴다. 화면을 띄우지 않고(SKIP_UI) 바로 맞춘다.
    private fun clockApp(intent: Intent) = context.startActivity(intent.putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    override suspend fun setAlarm(time: java.time.LocalTime, label: String, days: List<java.time.DayOfWeek>) = clockApp(
        Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, time.hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, time.minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, label)
            .apply {
                // java.time은 월=1…일=7, Calendar는 일=1…토=7
                if (days.isNotEmpty()) putExtra(AlarmClock.EXTRA_DAYS, ArrayList(days.map { it.value % 7 + 1 }))
            },
    )

    // 되돌리기는 없다: 삼성 시계는 DISMISS_ALARM을 받으면 알람 목록만 열고, DISMISS_TIMER는 도는 타이머도 울리는 타이머도 그대로 둔다 (2026-12-16).
    // 카드의 "시계에서 보기"로 사용자가 끈다.
    override suspend fun setTimer(seconds: Int, label: String) = clockApp(
        Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds).putExtra(AlarmClock.EXTRA_MESSAGE, label),
    )

    /** 나중에 알릴 것을 예약한다 (Background.kt의 [Watches]). 알림은 앱 밖에서 오니 권한을 지금 묻는다. */
    override suspend fun watch(w: Watch) {
        need(android.Manifest.permission.POST_NOTIFICATIONS)
        if (w.what == "걸음") need(HealthPermissions.READ_STEPS, HealthPermissions.READ_HEALTH_DATA_IN_BACKGROUND)
        Watches.add(context, w)
    }

    override suspend fun unwatch(id: Long) = Watches.remove(context, id)

    /** 대략적인 위치(동네 수준). 정확한 위치 권한은 받지 않는다. */
    override suspend fun location(): Place? {
        need(ACCESS_COARSE_LOCATION)
        val manager = context.getSystemService(LocationManager::class.java)
        val provider = if (manager.hasProvider(LocationManager.FUSED_PROVIDER)) LocationManager.FUSED_PROVIDER else LocationManager.NETWORK_PROVIDER
        val fix = kotlinx.coroutines.withTimeoutOrNull(15_000) {
            suspendCancellableCoroutine { k ->
                val cancel = android.os.CancellationSignal()
                k.invokeOnCancellation { cancel.cancel() }
                manager.getCurrentLocation(provider, cancel, { it.run() }) { k.resume(it) }
            }
        } ?: manager.getLastKnownLocation(provider) ?: return null
        val address = kotlinx.coroutines.withTimeoutOrNull(10_000) {
            suspendCancellableCoroutine { k ->
                if (!Geocoder.isPresent()) k.resume("") else Geocoder(context, java.util.Locale.KOREA).getFromLocation(fix.latitude, fix.longitude, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(found: MutableList<android.location.Address>) {
                        val a = found.firstOrNull()
                        k.resume(listOfNotNull(a?.adminArea, a?.subLocality ?: a?.locality, a?.thoroughfare).distinct().joinToString(" "))
                    }
                    override fun onError(message: String?) = k.resume("")
                })
            }
        } ?: ""
        return Place(fix.latitude, fix.longitude, fix.accuracy, address)
    }

    /** 장소 이름의 좌표. 먼저 한국 안에서 찾고, 없으면 세계에서 찾는다. */
    override suspend fun geocode(name: String): Place? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, java.util.Locale.KOREA)
        suspend fun find(korea: Boolean) = kotlinx.coroutines.withTimeoutOrNull(10_000) {
            suspendCancellableCoroutine { k ->
                val listener = object : Geocoder.GeocodeListener {
                    override fun onGeocode(found: MutableList<android.location.Address>) = k.resume(found.firstOrNull())
                    override fun onError(message: String?) = k.resume(null)
                }
                if (korea) geocoder.getFromLocationName(name, 1, 33.0, 124.5, 38.7, 131.9, listener) else geocoder.getFromLocationName(name, 1, listener)
            }
        }
        val a = find(korea = true) ?: find(korea = false) ?: return null
        return Place(a.latitude, a.longitude, 0f, (a.getAddressLine(0) ?: "").removePrefix("대한민국 "))
    }

    /** Open-Meteo 예보 (열쇠 없음). 보내는 것은 좌표뿐이다. */
    override suspend fun forecast(lat: Double, lon: Double): Forecast = withContext(Dispatchers.IO) {
        val url = java.net.URL(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,apparent_temperature,weather_code" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&hourly=precipitation_probability&timezone=auto&forecast_days=7",
        )
        val c = url.openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        val json = try { org.json.JSONObject(c.inputStream.bufferedReader().readText()) } finally { c.disconnect() }
        val now = json.getJSONObject("current")
        val d = json.getJSONObject("daily")
        val days = (0 until d.getJSONArray("time").length()).map { i ->
            DayWeather(
                LocalDate.parse(d.getJSONArray("time").getString(i)), d.getJSONArray("weather_code").optInt(i),
                d.getJSONArray("temperature_2m_max").optDouble(i), d.getJSONArray("temperature_2m_min").optDouble(i),
                d.getJSONArray("precipitation_probability_max").optInt(i),
            )
        }
        // 오늘은 남은 시간의 비 확률로 (하루 값은 지나간 아침 비까지 센다)
        val h = json.optJSONObject("hourly")
        val rest = h?.let { o ->
            val t = o.getJSONArray("time"); val p = o.getJSONArray("precipitation_probability")
            restOfDay((0 until t.length()).map { t.getString(it) }, (0 until p.length()).map { p.optInt(it) }, now.getString("time"))
        }
        val fixed = if (rest != null && days.isNotEmpty()) listOf(days[0].copy(rain = rest)) + days.drop(1) else days
        Forecast(now.getDouble("temperature_2m"), now.getDouble("apparent_temperature"), now.getInt("weather_code"), fixed)
    }

    override suspend fun mac(action: String, value: String): org.json.JSONObject = withContext(Dispatchers.IO) {
        val c = overTailscale(context, server().replace(Regex(":8080$"), ":8081") + "/run")
        c.connectTimeout = 5_000
        c.readTimeout = 15_000
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Authorization", "Bearer ${Keys.model}")
        c.setRequestProperty("Content-Type", "application/json")
        try {
            c.outputStream.use { it.write(org.json.JSONObject().put("action", action).put("value", value).toString().toByteArray()) }
            val ok = c.responseCode == 200
            val body = org.json.JSONObject((if (ok) c.inputStream else c.errorStream).bufferedReader().readText())
            if (!ok) throw MacRefused(body.optString("error", "맥이 거절했습니다"))
            body
        } finally { c.disconnect() }
    }

    /** 네이버 검색 (NAVER API HUB, 네이버 클라우드). 2026-07-31부터 새 열쇠는 개발자센터(openapi.naver.com)가 아니라 여기서만 받는다. 보내는 것은 검색어뿐이다. 굵게(<b>)와 &amp; 같은 HTML은 글로 바꾼다. */
    override suspend fun search(query: String, kind: String): List<Found> = withContext(Dispatchers.IO) {
        if (Keys.naverId.isEmpty() || Keys.naverSecret.isEmpty()) throw UnsupportedOperationException()
        val api = when (kind) { "web" -> "webkr"; "news" -> "news"; "local" -> "local"; else -> "blog" }
        val url = java.net.URL(
            "https://naverapihub.apigw.ntruss.com/search/v1/$api?query=${java.net.URLEncoder.encode(query, "UTF-8")}" +
                "&display=${if (api == "local") 5 else 10}" + if (api == "news") "&sort=date" else "",
        )
        val c = url.openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        c.setRequestProperty("X-NCP-APIGW-API-KEY-ID", Keys.naverId)
        c.setRequestProperty("X-NCP-APIGW-API-KEY", Keys.naverSecret)
        val json = try { org.json.JSONObject(c.inputStream.bufferedReader().readText()) } finally { c.disconnect() }
        fun plain(s: String) = android.text.Html.fromHtml(s, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim()
        val items = json.optJSONArray("items") ?: return@withContext emptyList()
        (0 until items.length()).map { i ->
            val o = items.getJSONObject(i)
            val time = when (api) {
                // 뉴스: "Mon, 30 Nov 2026 09:12:00 +0900", 블로그: "20261130"
                "news" -> runCatching { java.time.ZonedDateTime.parse(o.optString("pubDate"), java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).let { "${it.monthValue}/${it.dayOfMonth}" } }.getOrDefault("")
                "blog" -> o.optString("postdate").takeIf { it.length == 8 }?.let { "${it.substring(4, 6).toInt()}/${it.substring(6).toInt()}" }.orEmpty()
                else -> ""
            }
            val text = if (api == "local") listOf(o.optString("category"), o.optString("roadAddress").ifEmpty { o.optString("address") }).filter { it.isNotBlank() }.joinToString(" · ")
                else plain(o.optString("description"))
            Found(plain(o.optString("title")), text, o.optString("link"), time, o.optString("telephone"))
        }
    }

    override suspend fun taxi(lat: Double, lon: Double): Boolean = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(taxiUri(lat, lon))).setPackage("com.kakao.taxi").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: android.content.ActivityNotFoundException) {
        false
    }


}

/**
 * 열쇠(맥의 모델 서버, 네이버 검색)는 APK에 넣지 않는다. 맥에서 `sh keys.sh`가 `files/keys.in`에 평문으로 넣으면 (한 줄에 하나: 모델, 네이버 ID, 네이버 Secret)
 * 처음 읽을 때 휴대폰 Keystore의 AES 열쇠로 암호화해 `files/keys.bin`에 두고 평문은 지운다. Keystore 열쇠는 휴대폰 밖으로 꺼낼 수 없다.
 * 앱을 다시 깔아도(`install -r`) 남고, 지우면 함께 지워진다.
 */
object Keys {
    @Volatile private var lines = emptyList<String>()
    val model get() = lines.getOrElse(0) { "" }
    val naverId get() = lines.getOrElse(1) { "" }
    val naverSecret get() = lines.getOrElse(2) { "" }

    /** 화면이 앞에 올 때마다 부른다 (앱이 켜진 채로 keys.sh를 돌려도 바로 쓰게). */
    fun load(dir: java.io.File) {
        val plain = java.io.File(dir, "keys.in")
        val sealed = java.io.File(dir, "keys.bin")
        if (plain.exists()) {
            sealed.writeBytes(seal(plain.readBytes()))
            plain.delete()
        }
        // 못 풀면 (Keystore 열쇠가 사라졌으면) 빈 값: 열쇠를 다시 넣으라고 안내한다.
        lines = runCatching { open(sealed.readBytes()).decodeToString().lines().map { it.trim() } }.getOrDefault(emptyList())
    }

    private fun secret(): javax.crypto.SecretKey {
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("keys", null) as? javax.crypto.SecretKey)?.let { return it }
        val p = android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT
        return javax.crypto.KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(android.security.keystore.KeyGenParameterSpec.Builder("keys", p).setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
        }.generateKey()
    }

    /** 앞 12바이트가 IV, 나머지가 암호문(GCM 꼬리 포함). */
    private fun seal(b: ByteArray): ByteArray {
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply { init(javax.crypto.Cipher.ENCRYPT_MODE, secret()) }
        return c.iv + c.doFinal(b)
    }

    private fun open(b: ByteArray): ByteArray = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        .apply { init(javax.crypto.Cipher.DECRYPT_MODE, secret(), javax.crypto.spec.GCMParameterSpec(128, b, 0, 12)) }
        .doFinal(b, 12, b.size - 12)
}

/** Tailscale이 기기에 주는 주소인지 (100.64.0.0/10, fd7a:115c:a1e0::/48). */
fun tailnet(a: java.net.InetAddress): Boolean = a.address.let { b ->
    if (b.size == 4) b[0] == 100.toByte() && b[1].toInt() and 0xC0 == 0x40
    else b.take(6) == listOf(0xfd, 0x7a, 0x11, 0x5c, 0xa1, 0xe0).map { it.toByte() }
}

/**
 * 맥으로 가는 연결. Tailscale의 VPN에 묶어서만 연다. Tailscale이 꺼져 있으면 100.x 주소가 지금 붙은 와이파이로 나가, 그 주소로 답하는
 * 아무 기계에나 열쇠와 기억과 대화를 평문으로 보냈다 (2026-12-28). 다른 곳으로 넘기는 답(redirect)도 따라가지 않는다.
 */
fun overTailscale(context: Context, url: String): java.net.HttpURLConnection {
    val net = context.getSystemService(android.net.ConnectivityManager::class.java)
    @Suppress("DEPRECATION") // 붙어 있는 망을 지금 바로 알려 주는 다른 길이 없다
    val vpn = net.allNetworks.firstOrNull { n ->
        net.getNetworkCapabilities(n)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true &&
            net.getLinkProperties(n)?.linkAddresses.orEmpty().any { tailnet(it.address) }
    } ?: throw java.io.IOException("Tailscale이 꺼져 있다")
    return (vpn.openConnection(java.net.URL(url)) as java.net.HttpURLConnection).apply { instanceFollowRedirects = false }
}
