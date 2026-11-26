package com.mneme.android

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mneme.android.backup.BackupSettings
import com.mneme.android.backup.BackupViewModel
import com.mneme.android.capture.CapturePage
import com.mneme.android.capture.CaptureScreen
import com.mneme.android.capture.CaptureViewModel
import com.mneme.android.library.LibraryScreen
import com.mneme.android.library.LibraryViewModel
import com.mneme.android.proposal.ProposalClient
import com.mneme.android.proposal.ProposalEnrollment
import com.mneme.android.speech.SpeechPhase
import com.mneme.android.speech.SpeechSessionController
import com.mneme.android.speech.SpeechState

class MainActivity : ComponentActivity() {
    private lateinit var capture: CaptureViewModel
    private lateinit var speech: SpeechSessionController
    private var speechState by mutableStateOf(SpeechState())
    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        speech.permissionResult(granted)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as MnemeApplication
        val models = ViewModelProvider(this, viewModelFactory {
            initializer { LibraryViewModel(app.libraryRepository) }
            initializer { BackupViewModel(app.backupRepository) }
            initializer { CaptureViewModel(app.captureRepository, app.proposalClient) }
        })
        val library = models[LibraryViewModel::class.java]
        val backup = models[BackupViewModel::class.java]
        capture = models[CaptureViewModel::class.java]
        speech = SpeechSessionController(
            applicationContext,
            onState = { state ->
                speechState = state
                state.attemptId?.let {
                    if (state.phase == SpeechPhase.IDLE) capture.finishSpeechDraft(it)
                    else capture.beginSpeechDraft(it)
                }
            },
            onTranscript = capture::receiveSpeechTranscript,
        )
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors) {
                MnemeShell(capture, library, backup, app.proposalClient, speechState, ::startSpeech, speech::stop, speech::cancel)
            }
        }
    }

    private fun startSpeech() {
        val captureState = capture.state
        if (captureState.page != CapturePage.DRAFTS || captureState.working || captureState.loading ||
            captureState.speechSaving || captureState.speechSaveFailed
        ) return
        val granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        speech.start(granted) { microphonePermission.launch(Manifest.permission.RECORD_AUDIO) }
    }

    override fun onResume() {
        super.onResume()
        speech.resume()
    }

    override fun onPause() {
        speech.pause()
        super.onPause()
    }

    override fun onStop() {
        speech.background()
        capture.flush()
        super.onStop()
    }

    override fun onDestroy() {
        speech.close()
        super.onDestroy()
    }
}

@Composable
private fun MnemeShell(
    capture: CaptureViewModel,
    library: LibraryViewModel,
    backup: BackupViewModel,
    proposalClient: ProposalClient,
    speech: SpeechState,
    onStartSpeech: () -> Unit,
    onStopSpeech: () -> Unit,
    onCancelSpeech: () -> Unit,
) {
    var destination by rememberSaveable { mutableStateOf(ShellDestination.start) }
    val backTarget = destination.backTarget
    val replacingLibrary = backup.state.libraryReplaced ||
        (backup.state.preview != null && backup.state.busy != null)
    BackHandler(enabled = backTarget != null) {
        if (!replacingLibrary) backTarget?.let { destination = it }
    }
    LaunchedEffect(backup.state.libraryReplaced) {
        if (backup.state.libraryReplaced) {
            library.onLibraryReplaced()
            capture.onLibraryReplaced()
            backup.acknowledgeReplacement()
        }
    }
    LaunchedEffect(capture.state.approvedConceptId) {
        if (capture.state.approvedConceptId != null) {
            library.retryList()
            capture.acknowledgeApproval()
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                for (tab in ShellDestination.entries) {
                    NavigationBarItem(
                        selected = tab == destination,
                        onClick = {
                            if (destination != tab) {
                                if (destination == ShellDestination.CAPTURE) {
                                    capture.leaveCapture { destination = tab }
                                } else {
                                    destination = tab
                                }
                            }
                        },
                        enabled = !capture.state.working && !library.state.working && !replacingLibrary &&
                            speech.phase == SpeechPhase.IDLE && !capture.state.speechSaving &&
                            !capture.state.speechSaveFailed,
                        icon = {
                            Icon(painterResource(tab.icon), contentDescription = null)
                        },
                        label = {
                            Text(stringResource(tab.title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                    )
                }
            }
        },
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
            key(destination) {
                when (destination) {
                    ShellDestination.CAPTURE -> CaptureScreen(
                        model = capture,
                        modifier = Modifier.widthIn(max = 560.dp).fillMaxSize(),
                        speech = speech,
                        onStartSpeech = onStartSpeech,
                        onStopSpeech = onStopSpeech,
                        onCancelSpeech = onCancelSpeech,
                    )
                    ShellDestination.LIBRARY -> LibraryScreen(
                        library,
                        Modifier.widthIn(max = 560.dp).fillMaxSize(),
                    )
                    else -> DestinationContent(
                        destination,
                        settingsContent = {
                            BackupSettings(backup, hasOpenEditor = library.state.editor != null)
                            ProposalEnrollment(proposalClient)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun DestinationContent(destination: ShellDestination, settingsContent: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(destination.title),
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.semantics { heading() },
        )
        if (destination == ShellDestination.SETTINGS) {
            Text(
                text = stringResource(
                    R.string.build_version,
                    BuildConfig.VERSION_NAME,
                    BuildConfig.VERSION_CODE,
                ),
                style = MaterialTheme.typography.titleMedium,
            )
            settingsContent()
        } else {
            Text(
                text = stringResource(destination.description),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val LightColors = lightColorScheme(
    primary = Color(0xFF265E4F),
    secondaryContainer = Color(0xFFD2EADD),
    onSecondaryContainer = Color(0xFF173C31),
    background = Color(0xFFF8F8F2),
    surface = Color(0xFFF8F8F2),
    surfaceContainer = Color(0xFFEBEFE7),
    onBackground = Color(0xFF1B2620),
    onSurface = Color(0xFF1B2620),
    onSurfaceVariant = Color(0xFF46534B),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA6D7C5),
    secondaryContainer = Color(0xFF2C5144),
    onSecondaryContainer = Color(0xFFD8F2E5),
    background = Color(0xFF131B17),
    surface = Color(0xFF131B17),
    surfaceContainer = Color(0xFF222D27),
    onBackground = Color(0xFFE1EBE3),
    onSurface = Color(0xFFE1EBE3),
    onSurfaceVariant = Color(0xFFBFCFC4),
)
