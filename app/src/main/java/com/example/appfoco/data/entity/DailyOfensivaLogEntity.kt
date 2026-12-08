package com.example.appfoco.data.entity

import androidx.room.Entity

@Entity(tableName = "daily_ofensiva_logs", primaryKeys = ["ofensivaId", "date"])
data class DailyOfensivaLogEntity(
    val ofensivaId: Long,
    val date: String,
    val streakCount: Int,
    val isAlive: Boolean
)
