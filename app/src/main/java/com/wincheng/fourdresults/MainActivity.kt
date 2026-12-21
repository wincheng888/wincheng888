package com.wincheng.fourdresults

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private val zone = ZoneId.of("Asia/Kuala_Lumpur")
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var store: DrawStore
    private lateinit var statusView: TextView
    private lateinit var content: LinearLayout
    private lateinit var tabs: LinearLayout

    private var draws: List<Draw> = emptyList()
    private var states: List<OperatorState> = emptyList()
    private var tab = TAB_RESULTS
    private var historyOperator = Operators.SINGAPORE
    private var query = ""
    private var loading = false
    private var lastUpdated: String = ""

    private val refreshTick = object : Runnable {
        override fun run() {
            if (inDrawWindow()) refresh(false)
            main.postDelayed(this, if (inDrawWindow()) 20_000 else 60_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = DrawStore(this)
        draws = store.load()
        states = latestStatesFromCache()
        createChannel()
        setContentView(buildShell())
        render()
        refresh(true)
    }

    override fun onResume() {
        super.onResume()
        main.removeCallbacks(refreshTick)
        main.postDelayed(refreshTick, 20_000)
    }

    override fun onPause() {
        main.removeCallbacks(refreshTick)
        super.onPause()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun buildShell(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(8))
        }
        val title = TextView(this).apply {
            text = "4D 开奖成绩"
            setTextColor(Color.WHITE)
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val refresh = Button(this).apply {
            text = "刷新"
            setOnClickListener { refresh(true) }
        }
        header.addView(title)
        header.addView(refresh)

        statusView = TextView(this).apply {
            setTextColor(MUTED)
            textSize = 13f
            setPadding(dp(16), 0, dp(16), dp(8))
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(12), dp(16))
        }
        scroll.addView(content)

        tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(CARD)
            setPadding(dp(6), dp(6), dp(6), dp(10))
        }
        listOf(TAB_RESULTS to "成绩", TAB_HISTORY to "历史", TAB_SEARCH to "查号", TAB_ABOUT to "关于").forEach { (id, label) ->
            tabs.addView(tabButton(id, label))
        }

        root.addView(header)
        root.addView(statusView)
        root.addView(scroll)
        root.addView(tabs)
        return root
    }

    private fun tabButton(id: Int, label: String): Button = Button(this).apply {
        text = label
        tag = id
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        setOnClickListener {
            tab = id
            render()
        }
    }

    private fun refresh(showLoading: Boolean) {
        if (loading) return
        loading = true
        if (showLoading) {
            statusView.text = "正在更新开奖成绩…"
        }
        executor.execute {
            val latest = ResultSources.refreshLatest()
            val history = if (showLoading || store.load().size < 12) {
                ResultSources.refreshHistory()
            } else {
                emptyList()
            }
            val merged = merge(store.load(), history + latest.mapNotNull { it.draw })
            store.save(merged)
            val updated = ZonedDateTime.now(zone).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
            main.post {
                val previousKeys = draws.filter { it.verified }.map { it.key() }.toSet()
                draws = merged
                states = latest.map { state ->
                    if (state.draw != null) state
                    else state.copy(draw = merged.filter { it.operator == state.operator }.maxByOrNull { it.date })
                }
                lastUpdated = updated
                loading = false
                notifyNewDraws(previousKeys, latest.mapNotNull { it.draw })
                render()
            }
        }
    }

    private fun merge(old: List<Draw>, incoming: List<Draw>): List<Draw> {
        val map = LinkedHashMap<String, Draw>()
        (old + incoming).forEach { draw ->
            if (draw.isComplete()) map[draw.key()] = draw
        }
        return map.values.sortedWith(compareByDescending<Draw> { it.date }.thenBy { it.operator })
    }

    private fun latestStatesFromCache(): List<OperatorState> = Operators.ORDER.map { operator ->
        OperatorState(
            operator,
            Operators.nameOf(operator),
            draws.filter { it.operator == operator }.maxByOrNull { it.date },
            null,
        )
    }

    private fun render() {
        statusView.text = when {
            loading -> "正在更新开奖成绩…"
            lastUpdated.isNotBlank() -> "更新于 $lastUpdated 马来西亚时间。最终成绩以营运商官方公布为准。"
            draws.isNotEmpty() -> "正在显示上次保存的成绩。最终成绩以营运商官方公布为准。"
            else -> "尚未取得成绩。请连接网络后刷新。"
        }
        for (i in 0 until tabs.childCount) {
            val button = tabs.getChildAt(i) as Button
            val selected = button.tag == tab
            button.setTextColor(if (selected) GOLD else Color.WHITE)
        }
        content.removeAllViews()
        when (tab) {
            TAB_RESULTS -> renderResults()
            TAB_HISTORY -> renderHistory()
            TAB_SEARCH -> renderSearch()
            else -> renderAbout()
        }
    }

    private fun renderResults() {
        val shown = if (states.isNotEmpty()) states else latestStatesFromCache()
        shown.forEach { state ->
            content.addView(resultCard(state))
        }
    }

    private fun renderHistory() {
        val chooser = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8))
        }
        Operators.ORDER.forEach { operator ->
            chooser.addView(Button(this).apply {
                text = shortName(operator)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setTextColor(if (historyOperator == operator) GOLD else Color.WHITE)
                setOnClickListener {
                    historyOperator = operator
                    render()
                }
            })
        }
        content.addView(chooser)
        val rows = draws.filter { it.operator == historyOperator }.sortedByDescending { it.date }
        if (rows.isEmpty()) {
            content.addView(message("还没有这家的历史成绩。"))
            return
        }
        rows.forEach { draw -> content.addView(resultCard(OperatorState(draw.operator, draw.operatorName, draw, null))) }
    }

    private fun renderSearch() {
        val input = EditText(this).apply {
            hint = "输入 4 位号码"
            setHintTextColor(MUTED)
            setTextColor(Color.WHITE)
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(4))
            setText(query)
            setBackgroundColor(CARD)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val button = Button(this).apply {
            text = "查询已开出的记录"
            setOnClickListener {
                query = input.text.toString().trim()
                render()
            }
        }
        content.addView(input)
        content.addView(button)
        content.addView(message("这里只查已经公布的开奖记录，不提供号码推荐。"))
        if (query.length != 4 || !query.all { it.isDigit() }) {
            if (query.isNotEmpty()) content.addView(message("请输入 4 位数字。"))
            return
        }
        val hits = draws.mapNotNull { draw ->
            draw.prizeOf(query)?.let { prize -> Triple(draw, prize, draw.date) }
        }.sortedByDescending { it.first.date }
        if (hits.isEmpty()) {
            content.addView(message("在已保存的成绩里，没有找到 $query。"))
            return
        }
        hits.forEach { (draw, prize, _) ->
            content.addView(message("${draw.date}  ${draw.operatorName}  第 ${draw.drawNo} 期  $prize"))
        }
    }

    private fun renderAbout() {
        content.addView(
            message(
                """
                本应用只展示已经公布的 4D 开奖号码，不售票、不接受投注、不兑奖，也不预测下一期号码。

                最终成绩以营运商官方公布为准。本应用与 Magnum、Sports Toto、Da Ma Cai、Singapore Pools 无隶属关系。

                Magnum、Da Ma Cai、Singapore Pools 的成绩读取自各家官网公开结果。Sports Toto 官网目前会拒绝自动读取，应用只在两个公开来源的号码完全一致时显示，并请你再以 sportstoto.com.my 核对。

                公开核对来源包括 4dlivetoday.com 与 lotto4ds.com。4DLiveToday 的数据采用 CC BY 4.0，使用时需保留来源说明。

                开奖日晚上 6:15 至 8:50，应用在打开时每 20 秒自动刷新。号码更新不需要重新安装应用。

                请理性对待彩票。未满 18 岁请勿使用。
                """.trimIndent(),
            ),
        )
        content.addView(Button(this).apply {
            text = if (notificationsEnabled()) "关闭开奖提醒" else "打开开奖提醒"
            setOnClickListener { toggleNotifications() }
        })
    }

    private fun resultCard(state: OperatorState): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(CARD)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            params.bottomMargin = dp(12)
            layoutParams = params
        }
        card.addView(label(state.operatorName, 18f, Color.WHITE, true))
        val draw = state.draw
        if (draw == null) {
            card.addView(label(state.error ?: "暂时没有成绩", 14f, MUTED, false))
            return card
        }
        card.addView(label("${draw.date}    第 ${draw.drawNo.ifBlank { "-" }} 期", 13f, MUTED, false))
        if (state.error != null) {
            card.addView(label("本次更新失败，下面是上次保存的成绩。${state.error}", 13f, GOLD, false))
        }
        card.addView(prizeRow("头奖", draw.first, "二奖", draw.second, "三奖", draw.third))
        card.addView(label("特别奖", 13f, MUTED, false))
        card.addView(numberGrid(draw.special))
        card.addView(label("安慰奖", 13f, MUTED, false))
        card.addView(numberGrid(draw.consolation))
        card.addView(label(draw.sourceNote, 12f, MUTED, false))
        return card
    }

    private fun prizeRow(vararg parts: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, dp(8))
        }
        for (i in parts.indices step 2) {
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            cell.addView(label(parts[i], 12f, MUTED, false).apply { gravity = Gravity.CENTER })
            cell.addView(label(parts[i + 1], 26f, GOLD, true).apply { gravity = Gravity.CENTER })
            row.addView(cell)
        }
        return row
    }

    private fun numberGrid(numbers: List<String>): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        numbers.chunked(5).forEach { line ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            line.forEach { number ->
                row.addView(label(number, 16f, Color.WHITE, true).apply {
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setPadding(0, dp(4), 0, dp(4))
                })
            }
            box.addView(row)
        }
        return box
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean): TextView = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(2), 0, dp(2))
    }

    private fun message(text: String): TextView = label(text, 14f, Color.WHITE, false).apply {
        setPadding(dp(4), dp(8), dp(4), dp(8))
    }

    private fun shortName(operator: String): String = when (operator) {
        Operators.MAGNUM -> "Magnum"
        Operators.DAMACAI -> "大马彩"
        Operators.TOTO -> "多多"
        else -> "新加坡"
    }

    private fun inDrawWindow(): Boolean {
        val now = ZonedDateTime.now(zone)
        val day = now.dayOfWeek
        val time = now.toLocalTime()
        val evening = !time.isBefore(LocalTime.of(18, 15)) && !time.isAfter(LocalTime.of(20, 50))
        return evening && day in setOf(DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
    }

    private fun notificationsEnabled(): Boolean =
        getSharedPreferences("settings", MODE_PRIVATE).getBoolean("notify", false)

    private fun toggleNotifications() {
        val enabled = !notificationsEnabled()
        if (enabled && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 20)
        }
        getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("notify", enabled).apply()
        render()
    }

    private fun notifyNewDraws(previous: Set<String>, latest: List<Draw>) {
        if (!notificationsEnabled() || previous.isEmpty()) return
        val fresh = latest.filter { it.verified && it.key() !in previous }
        if (fresh.isEmpty()) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val text = fresh.joinToString("、") { "${it.operatorName} ${it.date}" } + " 成绩已更新"
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("4D 开奖成绩")
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(1001, notification)
    }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL, "开奖提醒", NotificationManager.IMPORTANCE_DEFAULT)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val TAB_RESULTS = 1
        private const val TAB_HISTORY = 2
        private const val TAB_SEARCH = 3
        private const val TAB_ABOUT = 4
        private const val CHANNEL = "draws"
        private val BG = Color.parseColor("#101114")
        private val CARD = Color.parseColor("#1C1E24")
        private val GOLD = Color.parseColor("#E2B84A")
        private val MUTED = Color.parseColor("#A7ABB4")
    }
}
