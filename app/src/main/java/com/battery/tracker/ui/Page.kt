package com.battery.tracker.ui

sealed interface Page {
    data object Home : Page
    data object Settings : Page
    data class Detail(val deviceId: Long) : Page
    data class StartCharge(val deviceId: Long) : Page
    data class EndCharge(val deviceId: Long, val sessionId: Long) : Page
    data class Manual(val deviceId: Long) : Page
}
