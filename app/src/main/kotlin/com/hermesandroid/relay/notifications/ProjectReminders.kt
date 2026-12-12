package com.hermesandroid.relay.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.hermesandroid.relay.MainActivity
import com.hermesandroid.relay.R
import com.hermesandroid.relay.network.upstream.HermesApiClient
import com.hermesandroid.relay.network.upstream.ProjectMemo
import com.hermesandroid.relay.ui.Screen
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class ProjectReminder(val id: String, val title: String, val dueAt: Long)

internal fun projectRemindersFor(memos: List<ProjectMemo>, now: Long): List<ProjectReminder> =
    memos.mapNotNull { memo ->
        val dueAt = memo.dueAt ?: return@mapNotNull null
        if (memo.type == "todo" && !memo.done && dueAt > now) {
            ProjectReminder(memo.id, memo.title, dueAt)
        } else null
    }.distinctBy { it.id }

internal object ProjectReminders {
    private const val TAG = "ProjectReminders"
    private const val CHANNEL_ID = "project_memo_reminders"
    private const val SNAPSHOT_KEY = "snapshot"
    private const val PROMPTED_KEY = "notification_permission_requested"
    private const val EXTRA_DUE_AT = "due_at"
    private const val NOTIFICATION_ID = 1
    private const val ACTION_DUE = "com.hermesandroid.relay.PROJECT_MEMO_DUE"

    @Serializable
    private data class Snapshot(val owner: String?, val reminders: List<ProjectReminder>)

    // The UI and receivers use the main thread. Serialize network operations so
    // a startup refresh cannot undo a confirmed deletion.
    private val updates = Mutex()

    suspend fun start(context: Context, owner: String?, api: HermesApiClient?) {
        updates.withLock {
            val cached = read(context)
            replace(context, if (cached.owner == owner) cached else Snapshot(owner, emptyList()))
            if (owner != null && api != null) refreshLocked(context, owner, api)
        }
    }

    suspend fun refresh(context: Context, owner: String, api: HermesApiClient): Result<List<ProjectMemo>> =
        updates.withLock { refreshLocked(context, owner, api) }

    private suspend fun refreshLocked(context: Context, owner: String, api: HermesApiClient) =
        api.getProjectMemos().onSuccess { memos ->
            replace(context, Snapshot(owner, projectRemindersFor(memos, System.currentTimeMillis())))
        }

    suspend fun delete(
        context: Context,
        owner: String,
        api: HermesApiClient,
        id: String,
    ): Result<Unit> = updates.withLock {
        // Keep the server mutation and its local alarm update together if the
        // user leaves Projects while the request is in flight.
        withContext(NonCancellable) {
            api.deleteProjectMemo(id).onSuccess {
                val cached = read(context)
                if (cached.owner == owner) {
                    replace(context, cached.copy(reminders = cached.reminders.filterNot { it.id == id }))
                    context.getSystemService(NotificationManager::class.java)
                        ?.cancel(alarmUri(owner, id).toString(), NOTIFICATION_ID)
                }
            }
        }
    }

    fun restore(context: Context) = replace(context, read(context))

    fun hasNotificationPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    fun claimNotificationPrompt(context: Context): Boolean {
        val preferences = preferences(context)
        if (hasNotificationPermission(context) || preferences.getBoolean(PROMPTED_KEY, false)) return false
        preferences.edit().putBoolean(PROMPTED_KEY, true).apply()
        return true
    }

    private fun preferences(context: Context) =
        context.getSharedPreferences(CHANNEL_ID, Context.MODE_PRIVATE)

    private fun read(context: Context): Snapshot {
        val stored = preferences(context).getString(SNAPSHOT_KEY, null)
        return stored?.let {
            runCatching { Json.decodeFromString<Snapshot>(it) }
                .onFailure { error -> Log.w(TAG, "Could not read memo reminder snapshot", error) }
                .getOrNull()
        } ?: Snapshot(null, emptyList())
    }

    private fun save(context: Context, snapshot: Snapshot) {
        preferences(context).edit().putString(SNAPSHOT_KEY, Json.encodeToString(snapshot)).apply()
    }

    private fun alarmUri(owner: String, id: String): Uri =
        Uri.Builder().scheme("relay-memo").authority("alarm").appendPath(owner).appendPath(id).build()

    private fun alarmIntent(context: Context, owner: String, id: String) =
        Intent(context, ProjectReminderReceiver::class.java).apply {
            action = ACTION_DUE
            data = alarmUri(owner, id)
        }

    private fun replace(context: Context, snapshot: Snapshot) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val previous = read(context)
        previous.owner?.let { owner ->
            previous.reminders.forEach { reminder ->
                val pending = PendingIntent.getBroadcast(
                    context, 0, alarmIntent(context, owner, reminder.id),
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
                )
                if (pending != null) {
                    manager.cancel(pending)
                    pending.cancel()
                }
            }
        }

        val now = System.currentTimeMillis()
        val next = snapshot.copy(reminders = snapshot.reminders.filter { it.dueAt > now })
        save(context, next)
        val owner = next.owner ?: return
        ensureChannel(context)
        next.reminders.forEach { reminder ->
            val intent = alarmIntent(context, owner, reminder.id).putExtra(EXTRA_DUE_AT, reminder.dueAt)
            val pending = PendingIntent.getBroadcast(
                context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
            )
            schedule(manager, reminder.dueAt, pending)
        }
    }

    private fun schedule(manager: AlarmManager, dueAt: Long, pending: PendingIntent) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()) {
            try {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, dueAt, pending)
                return
            } catch (error: SecurityException) {
                Log.w(TAG, "Exact alarm access changed while scheduling", error)
            }
        }
        Log.i(TAG, "Exact alarm unavailable; scheduling an inexact memo reminder")
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, dueAt, pending)
    }

    private fun ensureChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.project_reminder_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
    }

    @SuppressLint("MissingPermission")
    fun deliver(context: Context, intent: Intent) {
        if (intent.action != ACTION_DUE) return
        val snapshot = read(context)
        val owner = snapshot.owner ?: return
        val dueAt = intent.getLongExtra(EXTRA_DUE_AT, 0)
        val reminder = snapshot.reminders.firstOrNull {
            it.dueAt == dueAt && alarmUri(owner, it.id) == intent.data
        } ?: return
        save(context, snapshot.copy(reminders = snapshot.reminders - reminder))
        if (!hasNotificationPermission(context)) return

        ensureChannel(context)
        val tapIntent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_NAV_ROUTE, Screen.Projects.route)
        val tap = PendingIntent.getActivity(context, 0, tapIntent, PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(reminder.title)
            .setContentText(context.getString(R.string.project_reminder_due))
            .setContentIntent(tap)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java)
            ?.notify(intent.data.toString(), NOTIFICATION_ID, notification)
    }
}

class ProjectReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = ProjectReminders.deliver(context, intent)
}

class ProjectReminderRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        ) {
            ProjectReminders.restore(context)
        }
    }
}
