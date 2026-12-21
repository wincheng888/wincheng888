package com.wincheng.fourdresults

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

object WinNotifier {
    const val CHANNEL = "lucky_win"

    fun ensureChannel(context: Context) {
        val sound = soundUri(context)
        val channel = NotificationChannel(CHANNEL, "中奖提醒", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "收藏号码开出时提醒"
            enableVibration(true)
            setSound(
                sound,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun checkAndNotify(context: Context, draws: List<Draw>, playSound: Boolean) {
        val favorites = FavoriteStore(context).load()
        if (favorites.isEmpty()) return
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val seen = prefs.getStringSet("seen_wins", emptySet())?.toMutableSet() ?: mutableSetOf()
        val messages = mutableListOf<String>()
        val latest = draws.groupBy { it.operator }.mapNotNull { (_, rows) -> rows.maxByOrNull { it.date } }
        favorites.forEach { combo ->
            latest.forEach { draw ->
                combo.numbers.forEach { number ->
                    val prize = draw.prizeOf(number) ?: return@forEach
                    val key = "${combo.id}|${draw.key()}|$number|$prize"
                    if (seen.add(key)) {
                        messages += "${draw.operatorName} ${draw.date}：收藏号码 $number 开出$prize"
                    }
                }
                if (combo.numbers.size >= 2) {
                    val hitPair = draw.topPairs().any { pair ->
                        combo.numbers.contains(pair.first) && combo.numbers.contains(pair.second)
                    }
                    if (hitPair) {
                        val key = "${combo.id}|${draw.key()}|jackpot"
                        if (seen.add(key)) {
                            messages += "${draw.operatorName} ${draw.date}：收藏组合对上积宝号码"
                        }
                    }
                }
            }
        }
        if (messages.isEmpty()) return
        prefs.edit().putStringSet("seen_wins", seen).apply()
        if (playSound) {
            runCatching {
                MediaPlayer.create(context, R.raw.lucky_win)?.apply {
                    setOnCompletionListener { it.release() }
                    start()
                }
            }
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 33
        ) {
            return
        }
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = messages.joinToString("\n")
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("收藏号码有开出")
            .setContentText(messages.first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSound(soundUri(context))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(2002, notification)
    }

    private fun soundUri(context: Context): Uri =
        Uri.parse("android.resource://${context.packageName}/${R.raw.lucky_win}")
}
