package com.mneme.android

import android.app.Application
import com.mneme.android.data.LearningRepository
import com.mneme.android.data.MnemeDatabase

class MnemeApplication : Application() {
    private val database by lazy { MnemeDatabase.open(this) }

    val learningRepository by lazy { LearningRepository(database) }
}
