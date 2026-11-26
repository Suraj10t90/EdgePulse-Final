package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.io.Serializable

@Entity(tableName = "sessions")
data class Session(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionName: String,
    val date: String,
    val time: String,
    val durationSeconds: Long,
    val formattedSize: String,
    val fileFormat: String,
    val logsJson: String
) : Serializable
