package com.nexalink.app.ui

import android.Manifest
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.projection.MediaProjectionManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import java.nio.ByteBuffer
import androidx.compose.ui.graphics.asImageBitmap
import com.nexalink.app.screen.ScreenCaptureService
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import android.content.ClipData
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.location.LocationManagerCompat
import androidx.core.content.ContextCompat
import android.content.ClipboardManager
import android.os.SystemClock
import android.os.Build
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nexalink.app.protocol.ApprovedOutboundConnection
import com.nexalink.app.security.SessionConsent
import com.nexalink.app.security.SessionCapability
import com.nexalink.app.security.WireHandshake
import com.nexalink.app.security.QuickInvite
import com.nexalink.app.protocol.SecureFrame
import com.nexalink.app.protocol.receiveDownload
import com.nexalink.app.rtc.Rendezvous
import com.nexalink.app.rtc.RtcStream
import com.nexalink.app.security.TrustedPeerStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.InetSocketAddress

@Composable
internal fun ConnectionCheck(
    peer: TrustedPeerStore.Peer,
    internet: Boolean = false,
    chat: Boolean = false,
    fileTransfer: Boolean = false,
    location: Boolean = false,
    receiving: Boolean = false,
    phoneLocation: Boolean = false,
    screen: Boolean = false,
    windowsScreen: Boolean = false,
    ongoingLocation: Boolean = false,
    remoteInput: Boolean = false,
    quickInvite: QuickInvite? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var capturePermission by remember { mutableStateOf<CompletableDeferred<ScreenCaptureService>?>(null) }
    val inputEvents = remember { Channel<ByteArray>(4) }
    var inputText by remember { mutableStateOf("") }
    val stopLocation = remember { AtomicBoolean(false) }
    val stopViewing = remember { AtomicBoolean(false) }
    val capturePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        capturePermission?.let { permission ->
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null && !permission.isCompleted) {
                try {
                    val startup = ScreenCaptureService.begin(context, result.resultCode, data)
                    startup.invokeOnCompletion { error ->
                        if (error != null) permission.completeExceptionally(error)
                    }
                    scope.launch {
                        try { permission.complete(startup.await()) }
                        catch (error: Exception) { permission.completeExceptionally(error) }
                    }
                } catch (error: Exception) {
                    permission.completeExceptionally(error)
                }
            } else {
                permission.completeExceptionally(IllegalStateException("Screen capture declined"))
            }
        }
    }
    var hasLocationPermission by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
            == PackageManager.PERMISSION_GRANTED)
    }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasLocationPermission = it
    }
    var downloadName by remember { mutableStateOf("") }
    var receivedCoordinates by remember { mutableStateOf<String?>(null) }
    var selectedFile by remember { mutableStateOf<Uri?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        selectedFile = it
    }
    var message by remember { mutableStateOf("") }
    var conversation by remember { mutableStateOf(emptyList<String>()) }
    var readyForMessage by remember { mutableStateOf(false) }
    var nextMessage by remember { mutableStateOf<Channel<ChatAction>?>(null) }
    var signalingUrl by remember { mutableStateOf("") }
    var roomCode by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("4242") }
    var code by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    DisposableEffect(context, ongoingLocation, remoteInput) {
        val lifecycle = (context as? LifecycleOwner)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                if (ongoingLocation) stopLocation.set(true)
                if (remoteInput) stopViewing.set(true)
            }
        }
        if (ongoingLocation || remoteInput) lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            inputEvents.cancel()
            pending?.complete(false)
            nextMessage?.cancel()
            capturePermission?.cancel()
            if (screen && !receiving && capturePermission != null) ScreenCaptureService.stop(context)
            stopViewing.set(true)
            stopLocation.set(true)
        }
    }

    fun start(create: Boolean) {
        val approval = CompletableDeferred<Boolean>()
        pending = approval
        val addressInput = host.trim()
        val portInput = port.toIntOrNull()
        val serverUrl = quickInvite?.server ?: signalingUrl.trim()
        val privateCode = quickInvite?.room ?: roomCode.trim()
        val file = selectedFile
        val name = downloadName.trim()
        receivedCoordinates = null
        stopViewing.set(false)
        stopLocation.set(false)
        while (inputEvents.tryReceive().isSuccess) Unit
        inputText = ""
        preview = null
        val outgoing = message.trim().toByteArray()
        val actions = Channel<ChatAction>(1)
        if (chat) nextMessage = actions
        conversation = emptyList()
        invite = ""
        status = "Connecting…"
        scope.launch {
            try {
                val confirmed = withContext(Dispatchers.IO) {
                    val confirm: (String) -> String? = { displayed ->
                        runBlocking {
                            withContext(Dispatchers.Main) { code = displayed }
                            if (withTimeoutOrNull(60_000) { approval.await() } == true) displayed else null
                        }
                    }
                    if (internet) {
                        val server = Rendezvous(serverUrl)
                        val room = if (create) {
                            val (newRoom, invitation) = server.create()
                            withContext(Dispatchers.Main) {
                                invite = invitation
                                status = "Share the room code with your paired peer."
                            }
                            newRoom
                        } else {
                            server.join(privateCode)
                        }
                        RtcStream(context, create).use { stream ->
                            withTimeout(180_000) { stream.negotiate(server, room) }
                            val material = if ((location || (screen && !windowsScreen)) && receiving) {
                                WireHandshake.respondWithKeystore(stream.input, stream.output, peer, confirm)
                            } else {
                                WireHandshake.initiateWithKeystore(
                                    stream.input, stream.output, peer, confirm, quickInvite?.mode?.id
                                )
                            }
                            check(material.peerId == peer.id)
                            val consent = SessionConsent()
                            val capability = when {
                                fileTransfer -> SessionCapability.FILE_TRANSFER
                                screen -> SessionCapability.SCREEN_VIEW
                                location -> SessionCapability.LOCATION
                                else -> SessionCapability.CHAT
                            }
                            consent.approve(peer.id, material.sessionId, capability, if (ongoingLocation) 300_000 else 60_000,
                                SystemClock.elapsedRealtime(), approval.await())
                            if (remoteInput) {
                                consent.approve(peer.id, material.sessionId, SessionCapability.REMOTE_INPUT,
                                    60_000, SystemClock.elapsedRealtime(), approval.await())
                            }
                            fun allowed() = consent.allowed(peer.id, material.sessionId, capability,
                                SystemClock.elapsedRealtime())
                            fun send(payload: ByteArray) {
                                check(allowed())
                                SecureFrame.send(stream.output, material.outboundCipher, material.sessionId, payload)
                            }
                            fun receive(): ByteArray {
                                check(allowed())
                                return SecureFrame.receive(stream.input, material.inboundCipher, material.sessionId)
                                    .also { check(allowed()) }
                            }

                            if (chat) {
                                var action: ChatAction = ChatAction.Message(outgoing)
                                while (action is ChatAction.Message) {
                                    currentCoroutineContext().ensureActive()
                                    val bytes = action.bytes
                                    send(CHAT_REQUEST + bytes)
                                    withContext(Dispatchers.Main) {
                                        conversation = (conversation + "You: ${bytes.decodeToString()}").takeLast(20)
                                        message = ""
                                        status = "Waiting for a reply…"
                                    }
                                    val reply = checkNotNull(decodeReply(receive())) { "Invalid chat reply" }
                                    currentCoroutineContext().ensureActive()
                                    send(RECEIPT)
                                    withContext(Dispatchers.Main) {
                                        conversation = (conversation + "Windows: $reply").takeLast(20)
                                        status = "Ready for the next message."
                                        readyForMessage = true
                                    }
                                    val next = withTimeoutOrNull(20_000) { actions.receive() } ?: ChatAction.End
                                    withContext(Dispatchers.Main) { readyForMessage = false }
                                    action = next
                                }
                                send(CHAT_END)
                                val ended = receive().contentEquals(CHAT_ENDED)
                                if (ended) send(RECEIPT)
                                stream.finish()
                                ended
                            } else if (screen && receiving) {
                                if (remoteInput) {
                                    withContext(Dispatchers.Main) { status = "Waiting for Windows to enable input." }
                                    check(receive().contentEquals(INPUT_READY))
                                }
                                var started = 0L
                                while (!stopViewing.get() &&
                                    (started == 0L || SystemClock.elapsedRealtime() - started < 25_000)) {
                                    currentCoroutineContext().ensureActive()
                                    if (remoteInput) {
                                        val event = inputEvents.tryReceive().getOrNull()
                                        if (event != null && !stopViewing.get()) {
                                            check(consent.allowed(peer.id, material.sessionId,
                                                SessionCapability.REMOTE_INPUT, SystemClock.elapsedRealtime()))
                                            send(INPUT_PREFIX + event)
                                            check(receive().contentEquals(INPUT_APPLIED))
                                        }
                                    }
                                    send(SCREEN_NEXT)
                                    val bitmap = decodeScreenFrame(receive())
                                    if (started == 0L) started = SystemClock.elapsedRealtime()
                                    withContext(Dispatchers.Main) {
                                        preview = bitmap
                                        status = if (remoteInput) "Windows input enabled." else "Viewing shared screen"
                                    }
                                    delay(750)
                                }
                                send(SCREEN_END)
                                val stopped = receive().contentEquals(SCREEN_ENDED)
                                if (stopped) send(RECEIPT)
                                stream.finish()
                                stopped
                            } else if (screen) {
                                val first = receive()
                                check(first.contentEquals(SCREEN_NEXT))
                                val permission = CompletableDeferred<ScreenCaptureService>()
                                withContext(Dispatchers.Main) {
                                    capturePermission = permission
                                    val manager = checkNotNull(context.getSystemService(MediaProjectionManager::class.java))
                                    capturePicker.launch(manager.createScreenCaptureIntent())
                                }
                                val capture = withTimeout(20_000) { permission.await() }
                                try {
                                    withContext(Dispatchers.Main) { status = "Sharing screen. Leave this screen to stop." }
                                    send(SCREEN_FRAME + capture.frame())
                                    while (true) {
                                        val command = receive()
                                        if (command.contentEquals(SCREEN_END)) break
                                        check(command.contentEquals(SCREEN_NEXT))
                                        currentCoroutineContext().ensureActive()
                                        send(SCREEN_FRAME + capture.frame())
                                    }
                                    send(SCREEN_ENDED)
                                    val stopped = receive().contentEquals(RECEIPT)
                                    stream.finish()
                                    stopped
                                } finally {
                                    ScreenCaptureService.stop(context)
                                }
                            } else if (fileTransfer && receiving) {
                                check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                                val job = currentCoroutineContext()
                                receiveDownload(context, name, ::send, ::receive) {
                                    job.ensureActive()
                                    check(allowed())
                                }
                                stream.finish()
                                true
                            } else if (fileTransfer) {
                                val source = checkNotNull(file)
                                checkNotNull(context.contentResolver.openInputStream(source)).use { input ->
                                    send("nexalink-file-v1".toByteArray())
                                    val buffer = ByteArray(32 * 1024)
                                    var total = 0
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val size = input.read(buffer)
                                        if (size < 0) break
                                        if (size == 0) continue
                                        total += size
                                        require(total <= 8 * 1024 * 1024) { "File exceeds 8 MiB" }
                                        send(byteArrayOf(1) + buffer.copyOf(size))
                                        check(receive().contentEquals("nexalink-file-chunk-ok-v1".toByteArray()))
                                    }
                                    send("nexalink-file-end-v1".toByteArray())
                                }
                                val saved = receive().contentEquals("nexalink-file-saved-v1".toByteArray())
                                if (saved) send(RECEIPT)
                                stream.finish()
                                saved
                            } else if (ongoingLocation) {
                                val started = SystemClock.elapsedRealtime()
                                withContext(Dispatchers.Main) {
                                    status = if (receiving) "Receiving approximate location updates."
                                        else "Sharing approximate location. Stop at any time."
                                }
                                if (receiving) {
                                    while (!stopLocation.get() && SystemClock.elapsedRealtime() - started < 275_000) {
                                        currentCoroutineContext().ensureActive()
                                        send(LOCATION_NEXT)
                                        val frame = receive()
                                        if (frame.contentEquals(LOCATION_ENDED)) {
                                            send(RECEIPT)
                                            stream.finish()
                                            return@withContext true
                                        }
                                        val coordinates = decodeCoordinates(frame)
                                        withContext(Dispatchers.Main) { receivedCoordinates = coordinates }
                                        repeat(50) { if (!stopLocation.get()) delay(100) }
                                    }
                                    send(LOCATION_STOP)
                                    check(receive().contentEquals(LOCATION_ENDED))
                                    send(RECEIPT)
                                } else {
                                    while (true) {
                                        val command = receive()
                                        if (command.contentEquals(LOCATION_STOP) || stopLocation.get() ||
                                            SystemClock.elapsedRealtime() - started >= 275_000) break
                                        check(command.contentEquals(LOCATION_NEXT))
                                        val coordinates = withTimeout(12_000) { approximateLocation(context) }
                                        currentCoroutineContext().ensureActive()
                                        if (stopLocation.get()) break
                                        send(LOCATION_PREFIX + coordinates.toByteArray())
                                    }
                                    send(LOCATION_ENDED)
                                    check(receive().contentEquals(RECEIPT))
                                }
                                stream.finish()
                                true
                            } else if (location && receiving) {
                                send(LOCATION_READY)
                                val coordinates = decodeCoordinates(receive())
                                send(LOCATION_RECEIVED)
                                check(receive().contentEquals(RECEIPT))
                                stream.finish()
                                withContext(Dispatchers.Main) { receivedCoordinates = coordinates }
                                true
                            } else if (location) {
                                if (phoneLocation) check(receive().contentEquals(LOCATION_READY))
                                val coordinates = withTimeout(15_000) { approximateLocation(context) }
                                send("nexalink-location-v1\u0000$coordinates".toByteArray())
                                val received = receive().contentEquals(LOCATION_RECEIVED)
                                if (received) send(RECEIPT)
                                stream.finish()
                                received
                            } else {
                                send(REQUEST)
                                val valid = receive().contentEquals(REPLY)
                                if (valid) send(RECEIPT)
                                stream.finish()
                                valid
                            }
                        }
                    } else {
                        val address = InetSocketAddress(InetAddress.getByName(addressInput), requireNotNull(portInput))
                        ApprovedOutboundConnection.connectAuthenticated(
                            address, peer, SessionConsent(), confirmCode = confirm,
                            approveChat = { runBlocking { approval.await() } }, timeoutMillis = 15_000
                        ).use { connection ->
                            connection.sendChat(REQUEST)
                            connection.receiveChat().contentEquals(REPLY)
                        }
                    }
                }
                status = when {
                    !confirmed -> "Unexpected connection response."
                    chat -> "Encrypted chat ended."
                    screen -> "Screen sharing ended."
                    fileTransfer && receiving -> "File saved to Downloads."
                    fileTransfer -> "Windows saved the encrypted transfer."
                    ongoingLocation -> "Location session ended."
                    location && receiving -> "Approximate location received."
                    location -> "Your paired device received your approximate location."
                    else -> "Encrypted connection check passed."
                }
            } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
                status = "Connection timed out."
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                status = if (internet) "Connection check ended. Check the room code, signaling URL and direct network route."
                    else "Connection check ended. Check the address, Windows listener, and approvals."
            } finally {
                code = null
                if (screen && !receiving && capturePermission != null) {
                    capturePermission?.cancel()
                    ScreenCaptureService.stop(context)
                    capturePermission = null
                }
                if (screen) preview = null
                readyForMessage = false
                nextMessage = null
                actions.cancel()
                pending = null
                invite = ""
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(when {
            remoteInput -> "Control ${peer.name}"
            screen && receiving -> "View ${peer.name}'s screen"
            screen -> "Share screen with ${peer.name}"
            chat -> "Chat with ${peer.name}"
            fileTransfer && receiving -> "Receive a file from ${peer.name}"
            fileTransfer -> "Send a file to ${peer.name}"
            location && receiving -> "Receive approximate location from ${peer.name}"
            location -> "Share approximate location with ${peer.name}"
            else -> "Check connection to ${peer.name}"
        })
        if (location && !receiving && !hasLocationPermission) {
            Button(onClick = { askLocation.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }) {
                Text("Allow approximate location")
            }
        }
        if (fileTransfer && receiving) {
            OutlinedTextField(downloadName, { downloadName = it.take(128) },
                label = { Text("Save as in Downloads") }, singleLine = true,
                enabled = pending == null, modifier = Modifier.fillMaxWidth())
        } else if (fileTransfer) {
            Button(enabled = pending == null, onClick = { filePicker.launch(arrayOf("*/*")) }) {
                Text(if (selectedFile == null) "Choose file (up to 8 MiB)" else "Choose another file")
            }
            if (selectedFile != null) Text("File selected")
        }
        if (chat) {
            OutlinedTextField(message, { message = it.take(4096) }, label = { Text("Message") },
                enabled = pending == null || readyForMessage, modifier = Modifier.fillMaxWidth())
            if (readyForMessage) {
                val bytes = message.trim().toByteArray()
                Button(enabled = bytes.size in 1..4096, onClick = {
                    if (nextMessage?.trySend(ChatAction.Message(bytes))?.isSuccess == true) {
                        readyForMessage = false
                    }
                }) { Text("Send message") }
                Button(onClick = {
                    if (nextMessage?.trySend(ChatAction.End)?.isSuccess == true) readyForMessage = false
                }) { Text("End chat") }
            }
        }
        if (internet) {
            val prepared = pending == null &&
                (!chat || (message.isNotBlank() && message.trim().toByteArray().size <= 4096)) &&
                (!fileTransfer || if (receiving) downloadName.isNotBlank() else selectedFile != null) &&
                (!location || receiving || hasLocationPermission)
            if (quickInvite != null) {
                Text(quickInvite.mode.label, style = MaterialTheme.typography.titleMedium)
                Button(enabled = prepared, onClick = { start(false) }) { Text("Connect to Windows") }
            } else {
                OutlinedTextField(signalingUrl, { signalingUrl = it.take(512) },
                    label = { Text("HTTPS signaling URL") }, singleLine = true,
                    enabled = pending == null, modifier = Modifier.fillMaxWidth())
                val ready = signalingUrl.startsWith("https://") && prepared
                Button(enabled = ready, onClick = { start(true) }) { Text("Create room") }
                OutlinedTextField(roomCode, { roomCode = it.take(128) },
                    label = { Text("Private room code") }, singleLine = true,
                    enabled = pending == null, modifier = Modifier.fillMaxWidth())
                Button(enabled = ready && roomCode.isNotBlank(), onClick = { start(false) }) { Text("Join room") }
            }
            if (invite.isNotEmpty()) {
                Button(onClick = {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                        ClipData.newPlainText("NexaLink room", invite)
                    )
                }) { Text("Copy private room code") }
            }
        } else {
            OutlinedTextField(host, { host = it.take(253) }, label = { Text("Windows IP address") },
                singleLine = true, enabled = pending == null, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(port, { port = it.take(5) }, label = { Text("Port") },
                singleLine = true, enabled = pending == null, modifier = Modifier.fillMaxWidth())
            Button(enabled = pending == null && host.isNotBlank() && (port.toIntOrNull() ?: 0) in 1..65535,
                onClick = { start(true) }) { Text("Check encrypted connection") }
        }

        code?.let { displayed ->
            val action = when {
                remoteInput -> "view the screen and send keyboard and mouse input"
                screen && receiving -> "view the shared screen"
                screen -> "share your screen"
                chat -> "chat and send your message"
                fileTransfer && receiving -> "receive the file"
                fileTransfer -> "send the selected file"
                ongoingLocation && receiving -> "receive live approximate location"
                ongoingLocation -> "share approximate location for this session"
                location && receiving -> "receive one approximate location"
                location -> "share your location once"
                else -> "run the encrypted check"
            }
            Text("Session code $displayed. Compare it with ${peer.name} before you $action.")
            Button(enabled = pending?.isCompleted == false, onClick = { pending?.complete(true) }) {
                Text(when {
                    remoteInput -> "Codes match. Request control"
                    screen && receiving -> "Codes match. View screen"
                    screen -> "Codes match. Share screen"
                    chat -> "Codes match. Send message"
                    fileTransfer && receiving -> "Codes match. Receive file"
                    fileTransfer -> "Codes match. Send file"
                    ongoingLocation && receiving -> "Codes match. Receive updates"
                    ongoingLocation -> "Codes match. Share updates"
                    location && receiving -> "Codes match. Receive location"
                    location -> "Codes match. Share once"
                    else -> "Codes match. Approve check"
                })
            }
            Button(enabled = pending?.isCompleted == false, onClick = { pending?.complete(false) }) {
                Text("Decline")
            }
        }
        if (status.isNotBlank()) Text(status)
        if (screen && !receiving && capturePermission?.isCompleted == true) {
            Button(onClick = { ScreenCaptureService.stop(context) }) { Text("Stop sharing") }
        }
        preview?.let { image ->
            val imageModifier = Modifier.fillMaxWidth().aspectRatio(image.width.toFloat() / image.height)
            val interactive = if (remoteInput) imageModifier.pointerInput(Unit) {
                detectTapGestures { tap ->
                    if (!stopViewing.get() && size.width > 0 && size.height > 0) {
                        val x = (tap.x / size.width * 10_000).roundToInt().coerceIn(0, 10_000)
                        val y = (tap.y / size.height * 10_000).roundToInt().coerceIn(0, 10_000)
                        inputEvents.trySend(ByteBuffer.allocate(5).put(1).putShort(x.toShort())
                            .putShort(y.toShort()).array())
                    }
                }
            } else imageModifier
            Image(image.asImageBitmap(), contentDescription = "Shared screen", modifier = interactive)
            if (remoteInput) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("←" to 4, "↑" to 5, "→" to 6, "↓" to 7).forEach { (label, key) ->
                        Button(onClick = { inputEvents.trySend(byteArrayOf(2, key.toByte())) }) { Text(label) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("Backspace" to 1, "Tab" to 2, "Enter" to 3).forEach { (label, key) ->
                        Button(onClick = { inputEvents.trySend(byteArrayOf(2, key.toByte())) }) { Text(label) }
                    }
                }
                OutlinedTextField(inputText, { inputText = it.take(128) }, label = { Text("Type on Windows") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                val textBytes = inputText.toByteArray()
                Button(enabled = textBytes.size in 1..128 && inputText.none(Char::isISOControl), onClick = {
                    if (inputEvents.trySend(byteArrayOf(3) + textBytes).isSuccess) inputText = ""
                }) { Text("Send text") }
            }
            Button(onClick = { stopViewing.set(true) }) { Text(if (remoteInput) "End control" else "Stop viewing") }
        }
        conversation.forEach { Text(it) }
        if (ongoingLocation && pending?.isCompleted == true) {
            Button(onClick = { stopLocation.set(true) }) { Text("Stop location session") }
        }
        receivedCoordinates?.let { Text("Approximate location: $it") }
    }
}

private val REQUEST = "nexalink-connection-check-v1".toByteArray()
private val REPLY = "nexalink-connection-ok-v1".toByteArray()


private val CHAT_REQUEST = "nexalink-chat-v1\u0000".toByteArray()
private val CHAT_REPLY = "nexalink-chat-reply-v1\u0000".toByteArray()

private fun decodeReply(payload: ByteArray): String? {
    if (payload.size !in (CHAT_REPLY.size + 1)..(CHAT_REPLY.size + 4096) ||
        !payload.copyOf(CHAT_REPLY.size).contentEquals(CHAT_REPLY)) return null
    return payload.decodeToString(startIndex = CHAT_REPLY.size, throwOnInvalidSequence = true)
        .takeIf { it.isNotBlank() }
}

private sealed interface ChatAction {
    data class Message(val bytes: ByteArray) : ChatAction
    data object End : ChatAction
}

private val CHAT_END = "nexalink-chat-end-v1".toByteArray()
private val CHAT_ENDED = "nexalink-chat-ended-v1".toByteArray()
private val RECEIPT = "nexalink-connection-received-v1".toByteArray()

private suspend fun approximateLocation(context: Context): String =
    suspendCancellableCoroutine { continuation ->
        val manager = checkNotNull(context.getSystemService(LocationManager::class.java))
        val provider = listOf("fused", LocationManager.NETWORK_PROVIDER)
            .firstOrNull { it in manager.getProviders(true) }
            ?: error("Enable location services")
        val cancellation = CancellationSignal()
        continuation.invokeOnCancellation { cancellation.cancel() }
        LocationManagerCompat.getCurrentLocation(manager, provider, cancellation, ContextCompat.getMainExecutor(context)) { fix ->
            val coordinates = fix?.let {
                val latitude = (it.latitude * 1000).roundToInt() / 1000.0
                val longitude = (it.longitude * 1000).roundToInt() / 1000.0
                "$latitude,$longitude"
            }
            continuation.resume(coordinates)
        }
    } ?: error("No location fix available")

private val LOCATION_READY = "nexalink-location-ready-v1".toByteArray()
private val LOCATION_RECEIVED = "nexalink-location-received-v1".toByteArray()
private val LOCATION_PREFIX = "nexalink-location-v1\u0000".toByteArray()

private fun decodeCoordinates(payload: ByteArray): String {
    require(payload.size <= 64 && payload.copyOf(LOCATION_PREFIX.size).contentEquals(LOCATION_PREFIX))
    val coordinates = payload.decodeToString(startIndex = LOCATION_PREFIX.size, throwOnInvalidSequence = true)
    val parts = coordinates.split(',')
    require(parts.size == 2)
    val latitude = requireNotNull(parts[0].toDoubleOrNull())
    val longitude = requireNotNull(parts[1].toDoubleOrNull())
    require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
    return "$latitude, $longitude"
}

private val SCREEN_NEXT = "nexalink-screen-next-v1".toByteArray()
private val SCREEN_END = "nexalink-screen-end-v1".toByteArray()
private val SCREEN_ENDED = "nexalink-screen-ended-v1".toByteArray()
private val SCREEN_FRAME = "nexalink-screen-frame-v1\u0000".toByteArray()

private fun decodeScreenFrame(payload: ByteArray): Bitmap {
    val length = payload.size - SCREEN_FRAME.size
    require(length in 1..47_000 && payload.copyOf(SCREEN_FRAME.size).contentEquals(SCREEN_FRAME))
    val dimensions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(payload, SCREEN_FRAME.size, length, dimensions)
    require(dimensions.outWidth in 1..320 && dimensions.outHeight in 1..320 &&
        dimensions.outMimeType == "image/jpeg")
    return checkNotNull(BitmapFactory.decodeByteArray(payload, SCREEN_FRAME.size, length))
}


private val LOCATION_NEXT = "nexalink-location-next-v1".toByteArray()
private val LOCATION_STOP = "nexalink-location-stop-v1".toByteArray()
private val LOCATION_ENDED = "nexalink-location-ended-v1".toByteArray()

private val INPUT_READY = "nexalink-input-ready-v1".toByteArray()
private val INPUT_PREFIX = "nexalink-input-v1\u0000".toByteArray()
private val INPUT_APPLIED = "nexalink-input-applied-v1".toByteArray()
