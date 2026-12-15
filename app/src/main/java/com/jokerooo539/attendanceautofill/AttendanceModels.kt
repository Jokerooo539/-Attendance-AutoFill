package com.jokerooo539.attendanceautofill

data class AttendanceRow(
    val employee: String,
    val block: String,
    val date: String,
    val status: String,
    val multiplier: Double,
    val advance: Int,
    val warning: String? = null
)
