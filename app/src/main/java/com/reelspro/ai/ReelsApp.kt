package com.reelspro.ai

import android.app.Application
import com.reelspro.ai.data.AppDatabase
import com.reelspro.ai.data.ProjectRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class ReelsApp : Application() {
    /** Scope for writes that must finish even when a screen closes (e.g. autosave). */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: AppDatabase by lazy { AppDatabase.create(this) }
    val repository: ProjectRepository by lazy { ProjectRepository(this, database.projectDao()) }
}
