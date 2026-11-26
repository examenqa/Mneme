package com.mneme.android

import android.app.Application
import com.mneme.android.backup.BackupRepository
import com.mneme.android.backup.RecoveryStore
import com.mneme.android.data.LearningRepository
import com.mneme.android.data.LibraryRepository
import com.mneme.android.data.MnemeDatabase
import com.mneme.android.data.TypedCaptureRepository
import com.mneme.android.proposal.ProposalClient

class MnemeApplication : Application() {
    internal val database by lazy { MnemeDatabase.open(this) }

    val learningRepository by lazy { LearningRepository(database) }
    val libraryRepository by lazy { LibraryRepository(database) }
    internal val captureRepository by lazy { TypedCaptureRepository(database) }
    internal val proposalClient by lazy { ProposalClient(this) }
    internal val backupRepository by lazy { BackupRepository(database, RecoveryStore(this)) }
}
