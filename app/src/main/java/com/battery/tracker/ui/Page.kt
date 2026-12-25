package com.battery.tracker.ui

sealed interface Page {
    data object Home : Page
    /** 记录页：设备档案（概览 / 充电记录 / 耗电统计 / 趋势 / 容量标定） */
    data object Records : Page
    data object Settings : Page
    data class Detail(val deviceId: Long) : Page
    data class StartCharge(val deviceId: Long) : Page
    data class EndCharge(val deviceId: Long, val sessionId: Long) : Page
    data class Manual(val deviceId: Long) : Page
}
