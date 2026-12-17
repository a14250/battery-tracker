package com.battery.tracker.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * 一个每隔 [intervalMs] 毫秒自增的时间源，用来驱动「x 分钟前」「预计下次充电」等
 * 相对时间文案的重新组合，避免页面长时间不刷新看起来卡在旧数据上。
 *
 * 只在界面处于前台可见（STARTED 及以上）时计时：App 切到后台后计时协程挂起，
 * 不会再每 10 秒唤醒主线程空转；回到前台立刻刷新一次。
 */
@Composable
fun rememberClockTicker(intervalMs: Long = 10_000L): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    var started by remember { mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            started = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(intervalMs, started) {
        if (!started) return@LaunchedEffect
        now = System.currentTimeMillis()
        while (isActive) {
            delay(intervalMs)
            now = System.currentTimeMillis()
        }
    }
    return now
}
