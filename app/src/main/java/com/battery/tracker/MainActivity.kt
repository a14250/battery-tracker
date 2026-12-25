package com.battery.tracker

import android.os.Build
import android.os.Bundle
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.battery.tracker.ui.AddRecordScreen
import com.battery.tracker.ui.AppTheme
import com.battery.tracker.ui.BgBottom
import com.battery.tracker.ui.BgTop
import com.battery.tracker.ui.DeviceDetailScreen
import com.battery.tracker.ui.EndChargeScreen
import com.battery.tracker.ui.HomeScreen
import com.battery.tracker.ui.InkDeep
import com.battery.tracker.ui.Page
import com.battery.tracker.ui.RecordsScreen
import com.battery.tracker.ui.SettingsScreen
import com.battery.tracker.ui.StartChargeScreen

class MainActivity : ComponentActivity() {

    private val db get() = (application as BatteryApp).db

    /**
     * 深色/浅色切换时系统只发一次 uiMode 变化。
     * 这里不重建 Activity（重建要重新 inflate 整棵视图，是卡顿的主因），
     * 只把状态栏/导航栏图标明暗重置一次，页面配色由 Compose 自己重组成新调色板。
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge()
        // 主题里的 windowBackground 只在 Activity 创建时套用一次；切换深色后它还是旧颜色，
        // 页面转场 / 手势返回时会从半透明的界面底下透出来（深色下看到的就是白屏闪烁）。
        applyWindowBackground()
    }

    /**
     * 窗口底色跟随系统明暗。
     * 主题里的 windowBackground 只在 Activity 创建那一刻套用，切换深色时不会重新取
     * values-night；页面转场是半透明的，旧底色就会从底下透出来（深色下表现为闪白）。
     */
    private fun applyWindowBackground() {
        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        window.setBackgroundDrawable(
            android.graphics.drawable.ColorDrawable(
                if (night) 0xFF000000.toInt() else 0xFFF2F2F7.toInt()
            )
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyWindowBackground()
        setContent {
            AppTheme {
                // 主题切换会重建 Activity，页面状态用 Saver 存下来，重建后不跳回首页
                var page by rememberSaveable(stateSaver = pageSaver) { mutableStateOf<Page>(Page.Home) }

                // 系统返回手势 / 返回键：逐级回退，只有在首页时才交还给系统（退到桌面）
                BackHandler(enabled = page != Page.Home) {
                    page = when (val current = page) {
                        Page.Home, Page.Settings, Page.Records -> Page.Home
                        is Page.Detail -> Page.Home
                        is Page.StartCharge -> Page.Detail(current.deviceId)
                        is Page.EndCharge -> Page.Detail(current.deviceId)
                        is Page.Manual -> Page.Detail(current.deviceId)
                    }
                }
                // 转场时两个页面都在淡入淡出（半透明），这层底色保证透出来的是主题背景色，
                // 而不是窗口背景（深色模式切换后窗口背景可能还是浅色，会闪一下白）。
                // 与 LiquidBackground 同一套渐变，但不重复画顶部光晕。
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(BgTop, InkDeep, BgBottom)))
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth()
                                .widthIn(max = 620.dp)
                        ) {
                        AnimatedContent(
                            targetState = page,
                            transitionSpec = {
                                val forward = pageDepth(targetState) >= pageDepth(initialState)
                                if (forward) {
                                    (slideInHorizontally(tween(300)) { it / 6 } + fadeIn(tween(220)))
                                        .togetherWith(slideOutHorizontally(tween(300)) { -it / 10 } + fadeOut(tween(200)))
                                } else {
                                    (slideInHorizontally(tween(300)) { -it / 6 } + fadeIn(tween(220)))
                                        .togetherWith(slideOutHorizontally(tween(300)) { it / 10 } + fadeOut(tween(200)))
                                }
                            },
                            label = "page"
                        ) { current ->
                            when (current) {
                            Page.Home -> HomeScreen(db.dao()) { page = it }

                            Page.Records -> RecordsScreen(db.dao()) { page = it }

                            Page.Settings -> SettingsScreen(onBack = { page = Page.Home })

                            is Page.Detail -> DeviceDetailScreen(
                                dao = db.dao(),
                                deviceId = current.deviceId,
                                onBack = { page = Page.Home },
                                onStart = { page = Page.StartCharge(current.deviceId) },
                                onEnd = { sessionId -> page = Page.EndCharge(current.deviceId, sessionId) },
                                onManual = { page = Page.Manual(current.deviceId) }
                            )

                            is Page.StartCharge -> StartChargeScreen(
                                dao = db.dao(),
                                deviceId = current.deviceId,
                                onDone = { page = Page.Detail(current.deviceId) }
                            )

                            is Page.EndCharge -> EndChargeScreen(
                                dao = db.dao(),
                                deviceId = current.deviceId,
                                sessionId = current.sessionId,
                                onDone = { page = Page.Detail(current.deviceId) }
                            )

                            is Page.Manual -> AddRecordScreen(
                                dao = db.dao(),
                                deviceId = current.deviceId,
                                onBack = { page = Page.Detail(current.deviceId) }
                            )
                            }
                        }
                        }
                    }
                }
            }
        }
    }

}

/** 把页面编码成一个字符串，供 Activity 重建（例如切换深色模式）后恢复 */
private val pageSaver = Saver<Page, String>(
    save = { page ->
        when (page) {
            Page.Home -> "home"
            Page.Records -> "records"
            Page.Settings -> "settings"
            is Page.Detail -> "detail:" + page.deviceId
            is Page.StartCharge -> "start:" + page.deviceId
            is Page.EndCharge -> "end:" + page.deviceId + ":" + page.sessionId
            is Page.Manual -> "manual:" + page.deviceId
        }
    },
    restore = { raw ->
        val parts = raw.split(":")
        when (parts[0]) {
            "home" -> Page.Home
            "records" -> Page.Records
            "settings" -> Page.Settings
            "detail" -> Page.Detail(parts[1].toLong())
            "start" -> Page.StartCharge(parts[1].toLong())
            "end" -> Page.EndCharge(parts[1].toLong(), parts[2].toLong())
            "manual" -> Page.Manual(parts[1].toLong())
            else -> Page.Home
        }
    }
)

/** 页面层级，用于判断前进还是返回，决定滑动方向 */
private fun pageDepth(page: Page): Int = when (page) {
    Page.Home -> 0
    // 记录是首页的平行视图（同一层），用底部标签栏切换，不做左右滑动的层级动画
    Page.Records -> 0
    Page.Settings -> 1
    is Page.Detail -> 1
    is Page.StartCharge -> 2
    is Page.EndCharge -> 2
    is Page.Manual -> 2
}
