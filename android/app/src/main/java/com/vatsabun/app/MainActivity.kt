package com.vatsabun.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        Repo.warmUp()
        setContent { App() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        val id = i?.getStringExtra("chatId")
        if (id != null) Repo.pendingOpen = id
    }

    override fun onStart() {
        super.onStart()
        Repo.onForeground(true)
    }

    override fun onStop() {
        super.onStop()
        Repo.onForeground(false)
    }
}

@Composable
fun App() {
    VatsabunTheme {
        val snack = remember { SnackbarHostState() }
        val notice = Repo.notice
        LaunchedEffect(notice) {
            if (notice != null) {
                snack.showSnackbar(notice)
                if (Repo.notice == notice) Repo.notice = null
            }
        }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            if (Repo.me == null) AuthScreen() else { SignedInRoot(); CallOverlay() }
            SnackbarHost(
                snack,
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 76.dp),
            )
        }
    }
}

@Composable
private fun SignedInRoot() {
    var stack by remember { mutableStateOf<List<Screen>>(listOf(Screen.Home)) }
    val pending = Repo.pendingOpen
    LaunchedEffect(pending) {
        if (pending != null) {
            stack = listOf(Screen.Home, Screen.ChatView(pending))
            Repo.pendingOpen = null
        }
    }
    BackHandler(enabled = stack.size > 1) { stack = stack.dropLast(1) }

    when (val s = stack.last()) {
        is Screen.Home -> HomeScreen(
            onOpenChat = { stack = stack + Screen.ChatView(it) },
            onNewChat = { stack = stack + Screen.NewChat },
            onNewGroup = { stack = stack + Screen.NewGroup },
        )
        is Screen.ChatView -> ChatScreen(
            s.id,
            onBack = { stack = stack.dropLast(1) },
            onInfo = { stack = stack + Screen.ChatDetails(s.id) },
        )
        is Screen.ChatDetails -> ChatDetailsScreen(
            s.id,
            onBack = { stack = stack.dropLast(1) },
            onLeft = { stack = listOf(Screen.Home) },
        )
        is Screen.NewChat -> NewChatScreen(
            onBack = { stack = stack.dropLast(1) },
            onOpened = { id -> stack = stack.dropLast(1) + Screen.ChatView(id) },
            onNewGroup = { stack = stack.dropLast(1) + Screen.NewGroup },
        )
        is Screen.NewGroup -> NewGroupScreen(
            onBack = { stack = stack.dropLast(1) },
            onCreated = { id -> stack = stack.dropLast(1) + Screen.ChatView(id) },
        )
    }
}
