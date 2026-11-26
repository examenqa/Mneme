package com.mneme.android

import android.app.Application
import com.mneme.android.backup.BackupRepository
import com.mneme.android.backup.RecoveryStore
import com.mneme.android.data.LearningRepository
import com.mneme.android.data.LibraryRepository
import com.mneme.android.data.MnemeDatabase
import com.mneme.android.data.TypedCaptureRepository

class MnemeApplication : Application() {
    internal val database by lazy { MnemeDatabase.open(this) }

    val learningRepository by lazy { LearningRepository(database) }
    val libraryRepository by lazy { LibraryRepository(database) }
    internal val captureRepository by lazy { TypedCaptureRepository(database) }
    internal val backupRepository by lazy { BackupRepository(database, RecoveryStore(this)) }
}
