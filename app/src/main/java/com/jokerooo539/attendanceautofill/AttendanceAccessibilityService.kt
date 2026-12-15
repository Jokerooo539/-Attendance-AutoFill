package com.jokerooo539.attendanceautofill

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.util.Log

/** Read-only discovery phase: logs visible text for the target app; never taps or submits. */
class AttendanceAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName?.toString() != "com.hsrapps.laborbook") return
        val root = rootInActiveWindow ?: return
        val visible = buildString {
            fun walk(node: android.view.accessibility.AccessibilityNodeInfo) {
                node.text?.toString()?.takeIf { it.isNotBlank() }?.let { append(it).append(" | ") }
                for (i in 0 until node.childCount) node.getChild(i)?.let(::walk)
            }
            walk(root)
        }
        Log.d("AttendanceAutoFill", "Target UI: $visible")
    }
    override fun onInterrupt() = Unit
}
