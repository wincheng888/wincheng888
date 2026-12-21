package com.wincheng.fourdresults

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
    private lateinit var favoriteStore: FavoriteStore
    private lateinit var jackpotStore: JackpotStore
    private lateinit var statusView: TextView
    private lateinit var content: LinearLayout
    private lateinit var tabs: LinearLayout

    private var draws: List<Draw> = emptyList()
    private var boards: List<JackpotBoard> = emptyList()
    private var favorites: List<FavoriteCombo> = emptyList()
    private var states: List<OperatorState> = emptyList()
    private var tab = TAB_RESULTS
    private var historyOperator = Operators.SINGAPORE
    private var query = ""
    private var draftCombo = ""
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
        favoriteStore = FavoriteStore(this)
        jackpotStore = JackpotStore(this)
        draws = store.load()
        boards = jackpotStore.load()
        favorites = favoriteStore.load()
        states = latestStatesFromCache()
        WinNotifier.ensureChannel(this)
        DrawRefreshWorker.schedule(this)
        askNotifyPermission()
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
            setBackgroundColor(Color.WHITE)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(8))
        }
        header.addView(TextView(this).apply {
            text = "4D 开奖成绩"
            setTextColor(Color.BLACK)
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(Button(this).apply {
            text = "刷新"
            setTextColor(Color.BLACK)
            setOnClickListener { refresh(true) }
        })
        statusView = TextView(this).apply {
            setTextColor(MUTED)
            textSize = 13f
            setPadding(dp(16), 0, dp(16), dp(8))
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(12), dp(16))
        }
        scroll.addView(content)
        tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(CARD)
            setPadding(dp(4), dp(6), dp(4), dp(10))
        }
        listOf(
            TAB_RESULTS to "成绩",
            TAB_HISTORY to "历史",
            TAB_SEARCH to "查号",
            TAB_FAVORITES to "收藏",
            TAB_ABOUT to "关于",
        ).forEach { (id, label) -> tabs.addView(tabButton(id, label)) }
        root.addView(header)
        root.addView(statusView)
        root.addView(scroll)
        root.addView(tabs)
        return root
    }

    private fun tabButton(id: Int, label: String): Button = Button(this).apply {
        text = label
        tag = id
        textSize = 12f
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        setOnClickListener {
            tab = id
            render()
        }
    }

    private fun refresh(showLoading: Boolean) {
        if (loading) return
        loading = true
        if (showLoading) statusView.text = "正在更新开奖成绩…"
        executor.execute {
            val latest = ResultSources.refreshLatest()
            val history = if (showLoading || store.load().size < 12) ResultSources.refreshHistory() else emptyList()
            val merged = merge(store.load(), history + latest.draws)
            store.save(merged)
            if (latest.boards.isNotEmpty()) jackpotStore.save(latest.boards)
            val updated = ZonedDateTime.now(zone).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
            main.post {
                draws = merged
                if (latest.boards.isNotEmpty()) boards = latest.boards
                states = latest.states.map { state ->
                    if (state.draw != null) state
                    else state.copy(draw = merged.filter { it.operator == state.operator }.maxByOrNull { it.date })
                }
                lastUpdated = updated
                loading = false
                WinNotifier.checkAndNotify(this, merged, playSound = true)
                render()
            }
        }
    }

    private fun merge(old: List<Draw>, incoming: List<Draw>): List<Draw> {
        val map = LinkedHashMap<String, Draw>()
        (old + incoming).forEach { draw -> if (draw.isComplete()) map[draw.key()] = draw }
        return map.values.sortedWith(compareByDescending<Draw> { it.date }.thenBy { it.operator })
    }

    private fun latestStatesFromCache(): List<OperatorState> = Operators.ORDER.map { operator ->
        OperatorState(operator, Operators.nameOf(operator), draws.filter { it.operator == operator }.maxByOrNull { it.date }, null)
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
            button.setTextColor(if (button.tag == tab) ACCENT else Color.BLACK)
        }
        content.removeAllViews()
        when (tab) {
            TAB_RESULTS -> renderResults()
            TAB_HISTORY -> renderHistory()
            TAB_SEARCH -> renderSearch()
            TAB_FAVORITES -> renderFavorites()
            else -> renderAbout()
        }
    }

    private fun renderResults() {
        val shown = if (states.isNotEmpty()) states else latestStatesFromCache()
        shown.forEach { content.addView(resultCard(it)) }
        boards.forEach { content.addView(boardCard(it)) }
    }

    private fun renderHistory() {
        val chooser = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        Operators.ORDER.chunked(4).forEach { rowIds ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            rowIds.forEach { operator ->
                row.addView(Button(this).apply {
                    text = shortName(operator)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setTextColor(if (historyOperator == operator) ACCENT else Color.BLACK)
                    setOnClickListener {
                        historyOperator = operator
                        render()
                    }
                })
            }
            chooser.addView(row)
        }
        content.addView(chooser)
        val rows = draws.filter { it.operator == historyOperator }.sortedByDescending { it.date }
        if (rows.isEmpty()) {
            content.addView(message("还没有这家的历史成绩。"))
            return
        }
        rows.forEach { content.addView(resultCard(OperatorState(it.operator, it.operatorName, it, null))) }
    }

    private fun renderSearch() {
        val input = numberInput("输入 4 位号码", query)
        content.addView(input)
        content.addView(Button(this).apply {
            text = "查询已开出的记录"
            setTextColor(Color.BLACK)
            setOnClickListener {
                query = input.text.toString().trim()
                render()
            }
        })
        content.addView(message("这里只查已经公布的开奖记录，不提供号码推荐。"))
        if (query.length != 4 || !query.all { it.isDigit() }) {
            if (query.isNotEmpty()) content.addView(message("请输入 4 位数字。"))
            return
        }
        val hits = draws.mapNotNull { draw -> draw.prizeOf(query)?.let { draw to it } }.sortedByDescending { it.first.date }
        if (hits.isEmpty()) {
            content.addView(message("在已保存的成绩里，没有找到 $query。"))
            return
        }
        hits.forEach { (draw, prize) ->
            content.addView(message("${draw.date}  ${draw.operatorName}  第 ${draw.drawNo.ifBlank { "-" }} 期  $prize"))
        }
    }

    private fun renderFavorites() {
        content.addView(message("输入自己喜欢的 4 位号码。多个号码用空格分开，就是一组组合。开奖后如果这组号码开出，会响中奖铃声并通知你。"))
        val input = numberInput("例如 2306 或 2306 0577", draftCombo)
        input.inputType = InputType.TYPE_CLASS_TEXT
        content.addView(input)
        content.addView(Button(this).apply {
            text = "加入收藏"
            setTextColor(Color.BLACK)
            setOnClickListener {
                draftCombo = input.text.toString()
                val numbers = draftCombo.split(Regex("[^0-9]+")).filter { it.length == 4 }
                if (numbers.isEmpty()) {
                    statusView.text = "请输入至少一个 4 位号码。"
                    return@setOnClickListener
                }
                favorites = favoriteStore.add(numbers.distinct())
                draftCombo = ""
                askNotifyPermission()
                render()
            }
        })
        if (favorites.isEmpty()) {
            content.addView(message("还没有收藏号码。"))
            return
        }
        favorites.forEach { combo ->
            val box = cardBox()
            box.addView(label(combo.numbers.joinToString("  "), 22f, Color.BLACK, true))
            val hits = draws.mapNotNull { draw ->
                val prizes = combo.numbers.mapNotNull { number -> draw.prizeOf(number)?.let { "$number $it" } }
                if (prizes.isEmpty()) null else "${draw.date} ${draw.operatorName}：${prizes.joinToString("，")}"
            }.sortedDescending().take(5)
            if (hits.isEmpty()) box.addView(label("已保存的成绩里暂时没有开出。", 13f, MUTED, false))
            hits.forEach { box.addView(label(it, 13f, Color.BLACK, false)) }
            box.addView(Button(this).apply {
                text = "删除这组"
                setTextColor(Color.BLACK)
                setOnClickListener {
                    favorites = favoriteStore.remove(combo.id)
                    render()
                }
            })
            content.addView(box)
        }
    }

    private fun renderAbout() {
        content.addView(
            message(
                """
                本应用只展示已经公布的开奖号码和积宝金额，不售票、不接受投注、不兑奖，也不预测号码。

                最终成绩以营运商官方公布为准。本应用与各营运商无隶属关系。

                Magnum、Da Ma Cai、Singapore Pools、Sabah 88、STC、Cash Sweep、豪龙的成绩和积宝金额读取自各家官网。Singapore 4D 没有积宝。Singapore Toto 的 Group 1 奖金来自 Singapore Pools 官网。

                Sports Toto 官网目前会拒绝自动读取。应用只在两个公开来源的号码一致时显示多多成绩，积宝金额若官网读不到就不会填写。请再以 sportstoto.com.my 核对。

                豪龙并非马来西亚财政部持牌彩票。

                收藏号码只保存在这台手机。开奖后若收藏号码开出，会发出中奖提醒铃声。应用大约每 15 分钟在后台检查一次，开奖时段打开应用时会更勤地刷新。

                请理性对待彩票。未满 18 岁请勿使用。
                """.trimIndent(),
            ),
        )
    }

    private fun resultCard(state: OperatorState): View {
        val card = cardBox()
        card.addView(label(state.operatorName, 18f, Color.BLACK, true))
        val draw = state.draw
        if (draw == null) {
            card.addView(label(state.error ?: "暂时没有成绩", 14f, MUTED, false))
            return card
        }
        card.addView(label("${draw.date}    第 ${draw.drawNo.ifBlank { "-" }} 期", 13f, MUTED, false))
        if (state.error != null) card.addView(label("本次更新失败，下面是上次保存的成绩。${state.error}", 13f, ACCENT, false))
        card.addView(prizeRow("头奖", draw.first, "二奖", draw.second, "三奖", draw.third))
        card.addView(label("特别奖", 13f, MUTED, false))
        card.addView(numberGrid(draw.special))
        card.addView(label("安慰奖", 13f, MUTED, false))
        card.addView(numberGrid(draw.consolation))
        if (draw.jackpots.isNotEmpty()) {
            card.addView(label("积宝奖金", 13f, MUTED, false))
            draw.jackpots.forEach { line ->
                card.addView(label("${line.label}    ${line.amount}", 16f, Color.BLACK, true))
            }
        }
        card.addView(label(draw.sourceNote, 12f, MUTED, false))
        return card
    }

    private fun boardCard(board: JackpotBoard): View {
        val card = cardBox()
        card.addView(label(board.operatorName, 18f, Color.BLACK, true))
        card.addView(label("${board.date}    第 ${board.drawNo} 期", 13f, MUTED, false))
        card.addView(label(board.numbers.joinToString("   ") + "  +  " + board.extra, 20f, Color.BLACK, true))
        board.prizes.forEach { card.addView(label("${it.label}    ${it.amount}", 16f, Color.BLACK, true)) }
        card.addView(label(board.sourceNote, 12f, MUTED, false))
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
            cell.addView(label(parts[i + 1], 26f, Color.BLACK, true).apply { gravity = Gravity.CENTER })
            row.addView(cell)
        }
        return row
    }

    private fun numberGrid(numbers: List<String>): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        numbers.chunked(5).forEach { line ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            line.forEach { number ->
                row.addView(label(number, 16f, Color.BLACK, true).apply {
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setPadding(0, dp(4), 0, dp(4))
                })
            }
            box.addView(row)
        }
        return box
    }

    private fun cardBox(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(CARD)
        setPadding(dp(14), dp(14), dp(14), dp(14))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        }
    }

    private fun numberInput(hint: String, value: String): EditText = EditText(this).apply {
        this.hint = hint
        setHintTextColor(MUTED)
        setTextColor(Color.BLACK)
        inputType = InputType.TYPE_CLASS_NUMBER
        setText(value)
        setBackgroundColor(CARD)
        setPadding(dp(12), dp(12), dp(12), dp(12))
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean): TextView = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(2), 0, dp(2))
    }

    private fun message(text: String): TextView = label(text, 14f, Color.BLACK, false).apply {
        setPadding(dp(4), dp(8), dp(4), dp(8))
    }

    private fun shortName(operator: String): String = when (operator) {
        Operators.MAGNUM -> "Magnum"
        Operators.DAMACAI -> "大马彩"
        Operators.TOTO -> "多多"
        Operators.SABAH -> "沙巴"
        Operators.STC -> "STC"
        Operators.CASHSWEEP -> "砂拉越"
        Operators.GD -> "豪龙"
        else -> "新加坡"
    }

    private fun inDrawWindow(): Boolean {
        val now = ZonedDateTime.now(zone)
        val time = now.toLocalTime()
        val evening = !time.isBefore(LocalTime.of(18, 0)) && !time.isAfter(LocalTime.of(21, 10))
        return evening
    }

    private fun askNotifyPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 20)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val TAB_RESULTS = 1
        private const val TAB_HISTORY = 2
        private const val TAB_SEARCH = 3
        private const val TAB_FAVORITES = 4
        private const val TAB_ABOUT = 5
        private val CARD = Color.parseColor("#F3F3F3")
        private val MUTED = Color.parseColor("#555555")
        private val ACCENT = Color.parseColor("#9A3412")
    }
}
