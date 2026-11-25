package com.mneme.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors) {
                MnemeShell()
            }
        }
    }
}

@Composable
private fun MnemeShell() {
    var destination by rememberSaveable { mutableStateOf(ShellDestination.start) }
    val backTarget = destination.backTarget
    BackHandler(enabled = backTarget != null) {
        backTarget?.let { destination = it }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                for (tab in ShellDestination.entries) {
                    NavigationBarItem(
                        selected = tab == destination,
                        onClick = { destination = tab },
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
                DestinationContent(destination)
            }
        }
    }
}

@Composable
private fun DestinationContent(destination: ShellDestination) {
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
        }
        Text(
            text = stringResource(destination.description),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
