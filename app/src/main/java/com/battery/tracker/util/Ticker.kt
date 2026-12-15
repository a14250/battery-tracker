package com.battery.tracker.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.runtime.LaunchedEffect

/**
 * 一个每隔 [intervalMs] 毫秒自增的时间源，用来驱动「x 分钟前」「预计下次充电」等
 * 相对时间文案的重新组合，避免页面长时间不刷新看起来卡在旧数据上。
 */
@Composable
fun rememberClockTicker(intervalMs: Long = 10_000L): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(intervalMs) {
        while (isActive) {
            now = System.currentTimeMillis()
            delay(intervalMs)
        }
    }
    return now
}
