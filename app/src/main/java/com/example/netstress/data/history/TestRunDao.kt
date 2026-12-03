package com.example.netstress.data.history

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TestRunDao {
    @Query("SELECT * FROM test_runs ORDER BY timestampMs DESC")
    fun getAllRuns(): Flow<List<TestRunEntity>>

    @Query("SELECT * FROM test_runs WHERE isRouter = 1 OR targetIp = :gatewayIp ORDER BY timestampMs DESC")
    fun getRouterRuns(gatewayIp: String): Flow<List<TestRunEntity>>

    @Query("SELECT * FROM test_runs WHERE id = :id LIMIT 1")
    fun observeRunById(id: Long): Flow<TestRunEntity?>

    @Query("SELECT * FROM test_runs WHERE id = :id LIMIT 1")
    suspend fun getRunById(id: Long): TestRunEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRun(run: TestRunEntity): Long

    @Query("DELETE FROM test_runs WHERE id = :id")
    suspend fun deleteRunById(id: Long)

    @Query("DELETE FROM test_runs")
    suspend fun clearAllRuns()
}
