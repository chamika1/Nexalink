package com.nexalink.app

import android.os.Bundle
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.ui.Alignment
import androidx.compose.runtime.key
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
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
import com.nexalink.app.ui.NexaLinkTheme
import com.nexalink.app.ui.HomeGlyph
import com.nexalink.app.ui.Glyph
import com.nexalink.app.ui.PageHeader
import com.nexalink.app.ui.PeerCard
import com.nexalink.app.ui.Entrance
import com.nexalink.app.ui.ConnectionCheck
import com.nexalink.app.security.TrustedPeerStore
import com.nexalink.app.security.InviteMode
import com.nexalink.app.security.QuickInvite

private enum class HomeTab(
    val title: String,
    val heading: String,
    val description: String,
    val glyph: HomeGlyph
) {
    DEVICES("Devices", "Your devices", "Pair devices, share files and start remote sessions.", HomeGlyph.DEVICES),
    CHAT("Chat", "Private chat", "Send encrypted messages to a paired device.", HomeGlyph.CHAT),
    LOCATION("Location", "Family location", "Share your approximate location when you choose.", HomeGlyph.LOCATION)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent { NexaLinkTheme { NexaLinkHome() } }
    }
}

@Composable
private fun NexaLinkHome() {
    var selected by rememberSaveable { mutableStateOf(HomeTab.DEVICES) }
    var showPairing by rememberSaveable { mutableStateOf(false) }
    var quickInvite by remember { mutableStateOf<QuickInvite?>(null) }
    var inviteDialog by rememberSaveable { mutableStateOf(false) }
    BackHandler(showPairing || quickInvite != null) {
        showPairing = false
        quickInvite = null
    }
    val colors = MaterialTheme.colorScheme
    Scaffold(
        containerColor = colors.background,
        topBar = {
            Row(
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 21.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(shape = MaterialTheme.shapes.small, color = colors.primaryContainer) {
                    Glyph(HomeGlyph.LINK, Modifier.size(35.dp).padding(8.dp), accent = true)
                }
                Text("NexaLink", style = MaterialTheme.typography.titleLarge)
            }
        },
        bottomBar = {
            NavigationBar(containerColor = colors.surface) {
                HomeTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selected == tab,
                        onClick = { selected = tab; showPairing = false; quickInvite = null },
                        icon = { Glyph(tab.glyph, Modifier.size(23.dp)) },
                        label = { Text(tab.title) },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = colors.primaryContainer,
                            selectedTextColor = colors.onSurface,
                            unselectedTextColor = colors.onSurfaceVariant
                        )
                    )
                }
            }
        }
    ) { padding ->
        key(selected, showPairing, quickInvite) {
            Entrance(
                Modifier.fillMaxSize().padding(padding)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = 20.dp)
            ) {
                val invited = quickInvite
                if (invited != null) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = { quickInvite = null }) { Text("‹  Back to devices") }
                        val mode = invited.mode
                        val screen = mode == InviteMode.VIEW || mode == InviteMode.CONTROL
                        ConnectionCheck(
                            invited.peer, internet = true, chat = mode == InviteMode.CHAT,
                            fileTransfer = mode == InviteMode.SEND_FILE || mode == InviteMode.RECEIVE_FILE,
                            location = mode == InviteMode.LOCATION,
                            receiving = screen || mode == InviteMode.RECEIVE_FILE,
                            screen = screen, windowsScreen = screen,
                            remoteInput = mode == InviteMode.CONTROL, quickInvite = invited
                        )
                    }
                } else if (showPairing) {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        TextButton(onClick = { showPairing = false }) { Text("‹  Back to devices") }
                        Text("Pair a device", style = MaterialTheme.typography.headlineMedium)
                        PairingScreen()
                    }
                } else {
                    PairedDevices(
                        selected,
                        onPair = { selected = HomeTab.DEVICES; showPairing = true },
                        onInvite = { inviteDialog = true }
                    )
                }
            }
        }
    }
    if (inviteDialog) {
        InviteDialog(
            onDismiss = { inviteDialog = false },
            onJoin = { inviteDialog = false; quickInvite = it }
        )
    }
}

@Composable
private fun InviteDialog(onDismiss: () -> Unit, onJoin: (QuickInvite) -> Unit) {
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Join with invite code") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Paste the code shared by the Windows user.")
                OutlinedTextField(code, { code = it.take(1800); error = null },
                    label = { Text("Invite code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = code.isNotBlank(), onClick = {
                val invite = runCatching { QuickInvite.parse(code) }.getOrNull()
                if (invite == null) {
                    error = "Invalid invite code. Copy the full code from Windows."
                } else if (invite.mode == InviteMode.RECEIVE_FILE && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    error = "Receiving files requires Android 10 or newer."
                } else {
                    onJoin(invite)
                }
            }) { Text("Continue") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun PairedDevices(tab: HomeTab, onPair: () -> Unit, onInvite: () -> Unit) {
    val chat = tab == HomeTab.CHAT
    val location = tab == HomeTab.LOCATION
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

    BackHandler(connectionPeer != null) { connectionPeer = null }
    val connecting = connectionPeer
    if (connecting != null) {
        Entrance(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = { connectionPeer = null }) { Text("‹  Back to trusted devices") }
                ConnectionCheck(connecting, internetConnection, chat, fileTransfer, location,
                    receiving, phoneLocation, screenSharing, windowsScreen, ongoingLocation, remoteInput)
            }
        }
        return
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageHeader(tab.heading, tab.description, tab.glyph)
        if (tab == HomeTab.DEVICES) {
            Button(onClick = onInvite, modifier = Modifier.fillMaxWidth()) { Text("Join with invite code") }
            TextButton(onClick = onPair) { Text("Pair a trusted device") }
        }
        if (peers.isEmpty()) {
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("No verified devices", style = MaterialTheme.typography.titleMedium)
                    Text("Pair a device to get started.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (tab != HomeTab.DEVICES) {
                        TextButton(onClick = onPair) { Text("Pair a device") }
                    }
                }
            }
        } else {
            Text("Trusted devices · ${peers.size}", style = MaterialTheme.typography.titleMedium)
        }
        for (peer in peers) {
            key(peer.id) {
                val openChat: (() -> Unit)? = if (chat) ({ internetConnection = true; connectionPeer = peer }) else null
                PeerCard(peer.name, tab.glyph, openChat) {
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
                    } else if (!chat) {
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
                        Text(peer.id, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { selectedPeer = peer }) {
                            Text("Remove device", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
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
