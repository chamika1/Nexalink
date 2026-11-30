package com.nexalink.app

import android.os.Bundle
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nexalink.app.ui.PairingScreen
import com.nexalink.app.ui.ConnectionCheck
import com.nexalink.app.security.TrustedPeerStore

private enum class HomeTab(val title: String) {
    DEVICES("Devices"), CHAT("Chat"), LOCATION("Location")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface { NexaLinkHome() } } }
    }
}

@Composable
private fun NexaLinkHome() {
    var selected by rememberSaveable { mutableStateOf(HomeTab.DEVICES) }
    var showPairingInfo by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        bottomBar = {
            NavigationBar {
                HomeTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selected == tab,
                        onClick = { selected = tab; showPairingInfo = false },
                        icon = { Text(tab.title.take(1)) },
                        label = { Text(tab.title) }
                    )
                }
            }
        }
    ) { padding: PaddingValues ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("NexaLink", style = MaterialTheme.typography.headlineLarge)
            when (selected) {
                HomeTab.DEVICES -> {
                    Text("My Devices", style = MaterialTheme.typography.headlineMedium)
                    Button(onClick = { showPairingInfo = !showPairingInfo }) {
                        Text(if (showPairingInfo) "Back to devices" else "Pair a device")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        if (showPairingInfo) PairingScreen()
                        else PairedDevices()
                    }
                }
                HomeTab.CHAT -> {
                    Text("Private Chat", style = MaterialTheme.typography.headlineMedium)
                    Column(modifier = Modifier.weight(1f)) { PairedDevices(chat = true) }
                }
                HomeTab.LOCATION -> {
                    Text("Family Location", style = MaterialTheme.typography.headlineMedium)
                    Column(modifier = Modifier.weight(1f)) { PairedDevices(location = true) }
                }
            }
            Text("Prototype v0.1", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun PairedDevices(chat: Boolean = false, location: Boolean = false) {
    val context = LocalContext.current
    val store = remember(context) { TrustedPeerStore(context) }
    var peers by remember(store) { mutableStateOf(store.list()) }
    var ongoingLocation by remember { mutableStateOf(false) }
    var remoteInput by remember { mutableStateOf(false) }
    var windowsScreen by remember { mutableStateOf(false) }
    var screenSharing by remember { mutableStateOf(false) }
    var receiving by remember { mutableStateOf(false) }
    var phoneLocation by remember { mutableStateOf(false) }
    var fileTransfer by remember { mutableStateOf(false) }
    var internetConnection by remember { mutableStateOf(false) }
    var connectionPeer by remember { mutableStateOf<TrustedPeerStore.Peer?>(null) }
    var selectedPeer by remember { mutableStateOf<TrustedPeerStore.Peer?>(null) }
    var error by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val connecting = connectionPeer
        if (connecting != null) {
            TextButton(onClick = { connectionPeer = null }) { Text("Back to trusted devices") }
            ConnectionCheck(connecting, internetConnection, chat, fileTransfer, location, receiving, phoneLocation, screenSharing, windowsScreen, ongoingLocation, remoteInput)
            return@Column
        }
        if (peers.isEmpty()) Text("No verified devices yet.")
        for (peer in peers) {
            Text(peer.name, style = MaterialTheme.typography.titleMedium)
            Text(peer.id)
            if (chat) {
                TextButton(onClick = { internetConnection = true; connectionPeer = peer }) { Text("Chat") }
                continue
            }
            if (location) {
                TextButton(onClick = {
                    ongoingLocation = false; receiving = false; phoneLocation = false; internetConnection = true; connectionPeer = peer
                }) { Text("Share once with Windows") }
                TextButton(onClick = {
                    ongoingLocation = false; receiving = false; phoneLocation = true; internetConnection = true; connectionPeer = peer
                }) { Text("Share once with Android") }
                TextButton(onClick = {
                    ongoingLocation = false; receiving = true; phoneLocation = true; internetConnection = true; connectionPeer = peer
                }) { Text("Receive from Android") }
                TextButton(onClick = {
                    ongoingLocation = true; receiving = false; phoneLocation = true
                    internetConnection = true; connectionPeer = peer
                }) { Text("Share live with Android") }
                TextButton(onClick = {
                    ongoingLocation = true; receiving = true; phoneLocation = true
                    internetConnection = true; connectionPeer = peer
                }) { Text("Receive live location") }
                continue
            }
            TextButton(onClick = { remoteInput = false; screenSharing = false; receiving = false; fileTransfer = false; internetConnection = true; connectionPeer = peer }) { Text("Check internet connection") }
            TextButton(onClick = { remoteInput = false; screenSharing = false; receiving = false; fileTransfer = false; internetConnection = false; connectionPeer = peer }) { Text("Check local connection") }
            TextButton(onClick = { remoteInput = false; screenSharing = false; receiving = false; fileTransfer = true; internetConnection = true; connectionPeer = peer }) { Text("Send file") }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                TextButton(onClick = {
                    remoteInput = false; screenSharing = false; receiving = true; fileTransfer = true; internetConnection = true; connectionPeer = peer
                }) { Text("Receive file") }
            }
            TextButton(onClick = {
                remoteInput = false; screenSharing = true; windowsScreen = false; receiving = false; fileTransfer = false
                internetConnection = true; connectionPeer = peer
            }) { Text("Share screen with Android") }
            TextButton(onClick = {
                remoteInput = false; screenSharing = true; windowsScreen = false; receiving = true; fileTransfer = false
                internetConnection = true; connectionPeer = peer
            }) { Text("View Android screen") }
            TextButton(onClick = {
                remoteInput = false; screenSharing = true; windowsScreen = true; receiving = true; fileTransfer = false
                internetConnection = true; connectionPeer = peer
            }) { Text("View Windows screen") }
            TextButton(onClick = {
                remoteInput = true; screenSharing = true; windowsScreen = true; receiving = true
                fileTransfer = false; internetConnection = true; connectionPeer = peer
            }) { Text("Control Windows") }
            TextButton(onClick = { selectedPeer = peer }) { Text("Remove device") }
        }
        if (error) Text("Could not remove the device.")
    }

    selectedPeer?.let { peer ->
        AlertDialog(
            onDismissRequest = { selectedPeer = null },
            title = { Text("Remove ${peer.name}?") },
            text = { Text("You’ll need to verify this device again before trusting it.") },
            confirmButton = {
                TextButton(onClick = {
                    error = runCatching { store.revoke(peer.id) }.isFailure
                    peers = store.list()
                    selectedPeer = null
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { selectedPeer = null }) { Text("Cancel") }
            }
        )
    }
}
