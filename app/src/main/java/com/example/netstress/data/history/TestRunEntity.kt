package com.example.netstress.data.history

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "test_runs")
data class TestRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val targetIp: String,
    val targetName: String,
    val isRouter: Boolean,
    val testType: String,
    val settingsSummary: String,
    val durationConfiguredSec: Int,
    val actualDurationMs: Long,
    val stoppedReason: String,
    val timestampMs: Long,
    val primaryMetricLabel: String,
    val primaryMetricValue: String,
    val minRttMs: Float?,
    val avgRttMs: Float?,
    val maxRttMs: Float?,
    val jitterMs: Float?,
    val packetLossPercent: Float?,
    val throughputMbps: Float?,
    val seriesJson: String
)
