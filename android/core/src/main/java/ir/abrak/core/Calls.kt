package ir.abrak.core

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule

/** Sends one call message to the other side through the server. */
fun interface CallSignaling {
    suspend fun signal(callId: String, kind: String, data: JsonElement?)
}

enum class CallPhase { RINGING_OUT, RINGING_IN, CONNECTING, CONNECTED, ENDED }

data class CallState(
    val id: String,
    /** Who is on the other side ("بابا", "ریحانه"). */
    val peer: String,
    val outgoing: Boolean,
    val phase: CallPhase,
    val muted: Boolean = false,
    val speaker: Boolean = false,
    /** elapsedRealtime when the audio connected, for the timer. */
    val connectedAt: Long = 0,
    /** Why it ended: "hangup" | "decline" | "missed" | "busy" | "taken" | "failed" | "offline". */
    val endReason: String = "",
)

/**
 * The one voice call this app can be in. WebRTC audio: Opus, the phone's
 * echo canceller, direct when possible, otherwise through the TURN relay the
 * server hands out. The server only passes the setup messages
 * (accept / offer / answer / ice / hangup) between the two apps.
 *
 * The app wires [signaling] and feeds [onSignal] from its event stream; the
 * call screen observes [state].
 */
@SuppressLint("StaticFieldLeak") // only the application context is kept
object Calls {
    private const val TAG = "AbrakCall"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<CallState?>(null)
    val state: StateFlow<CallState?> = _state

    private var ctx: Context? = null
    private var signaling: CallSignaling? = null
    private var ice: List<IceServer> = emptyList()

    private var factory: PeerConnectionFactory? = null
    private var adm: JavaAudioDeviceModule? = null
    private var source: AudioSource? = null
    private var track: AudioTrack? = null
    private var pc: PeerConnection? = null
    private val pendingIce = mutableListOf<IceCandidate>()
    private var remoteSet = false
    private var connectTimeout: Job? = null

    private var ringtone: android.media.Ringtone? = null
    private var ringback: ToneGenerator? = null
    private var savedAudioMode = AudioManager.MODE_NORMAL

    val active: Boolean get() = _state.value?.let { it.phase != CallPhase.ENDED } == true

    /**
     * Phone at the ear: the proximity sensor turns the screen off (no cheek
     * taps on "end" or "mute"), like a normal phone call. Held while the call
     * is placed or talking and the sound is not on the loudspeaker.
     */
    private var proximity: android.os.PowerManager.WakeLock? = null

    init {
        scope.launch {
            _state.collect { s ->
                val ear = s != null && !s.speaker &&
                    (s.phase == CallPhase.RINGING_OUT || s.phase == CallPhase.CONNECTING || s.phase == CallPhase.CONNECTED)
                setProximity(ear)
            }
        }
    }

    private fun setProximity(on: Boolean) {
        val held = proximity?.isHeld == true
        if (on == held) return
        if (!on) {
            // Wait for the face to move away before the screen comes back.
            runCatching { proximity?.release(android.os.PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY) }
            return
        }
        val pm = ctx?.getSystemService(android.os.PowerManager::class.java) ?: return
        if (!pm.isWakeLockLevelSupported(android.os.PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) return
        if (proximity == null) {
            proximity = pm.newWakeLock(android.os.PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "abrak:call-ear")
                .apply { setReferenceCounted(false) }
        }
        // Safety cap; renewed on the next state change of a long call.
        runCatching { proximity?.acquire(3 * 60 * 60 * 1000L) }
    }

    /** We called and the server accepted: ring until the other side answers. */
    fun outgoing(context: Context, callId: String, peer: String, iceServers: List<IceServer>, sig: CallSignaling) {
        if (active) return
        setup(context, iceServers, sig)
        _state.value = CallState(callId, peer, outgoing = true, phase = CallPhase.RINGING_OUT)
        startRingback()
    }

    /** The other side is calling us. Returns false if we're already in a call. */
    fun incoming(context: Context, callId: String, peer: String, iceServers: List<IceServer>, sig: CallSignaling): Boolean {
        if (active) {
            scope.launch { runCatching { sig.signal(callId, "decline", null) } }
            return false
        }
        setup(context, iceServers, sig)
        _state.value = CallState(callId, peer, outgoing = false, phase = CallPhase.RINGING_IN)
        startRinging()
        return true
    }

    fun accept() {
        val s = _state.value ?: return
        if (s.phase != CallPhase.RINGING_IN) return
        stopTones()
        _state.value = s.copy(phase = CallPhase.CONNECTING)
        startAudio()
        // The caller makes the offer once it hears "accept".
        send(s.id, "accept", null)
        armConnectTimeout()
    }

    fun decline() {
        val s = _state.value ?: return
        send(s.id, "decline", null)
        end("decline")
    }

    fun hangup() {
        val s = _state.value ?: return
        if (s.phase == CallPhase.ENDED) return
        send(s.id, "hangup", null)
        end("hangup")
    }

    fun toggleMute() {
        val s = _state.value ?: return
        val m = !s.muted
        track?.setEnabled(!m)
        _state.value = s.copy(muted = m)
    }

    fun toggleSpeaker() {
        val s = _state.value ?: return
        val on = !s.speaker
        _state.value = s.copy(speaker = on)
        route()
    }

    /** The call screen was closed after the end. */
    fun clear() {
        if (_state.value?.phase == CallPhase.ENDED) _state.value = null
    }

    /** A "call_signal" event for us. */
    fun onSignal(callId: String, kind: String, data: JsonElement?) {
        // Event streams deliver on their own threads; all call work happens on main.
        scope.launch { handleSignal(callId, kind, data) }
    }

    private fun handleSignal(callId: String, kind: String, data: JsonElement?) {
        val s = _state.value ?: return
        if (s.id != callId || s.phase == CallPhase.ENDED) return
        when (kind) {
            "accept" -> if (s.outgoing && s.phase == CallPhase.RINGING_OUT) {
                stopTones()
                _state.value = s.copy(phase = CallPhase.CONNECTING)
                startAudio()
                makeOffer()
                armConnectTimeout()
            }
            "offer" -> if (!s.outgoing) data?.let { answerOffer(it) }
            "answer" -> if (s.outgoing) data?.let { setRemote(it) }
            "ice" -> data?.let { addIce(it) }
            "decline", "hangup", "missed", "taken", "busy" -> end(kind)
        }
    }

    // ---- WebRTC ----

    private fun setup(context: Context, iceServers: List<IceServer>, sig: CallSignaling) {
        ctx = context.applicationContext
        ice = iceServers
        signaling = sig
        remoteSet = false
        pendingIce.clear()
    }

    private fun startAudio() {
        val c = ctx ?: return
        try {
            PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(c).createInitializationOptions())
            val module = JavaAudioDeviceModule.builder(c)
                .setUseHardwareAcousticEchoCanceler(true)
                .setUseHardwareNoiseSuppressor(true)
                .createAudioDeviceModule()
            adm = module
            val f = PeerConnectionFactory.builder().setAudioDeviceModule(module).createPeerConnectionFactory()
            factory = f
            val src = f.createAudioSource(MediaConstraints())
            source = src
            val t = f.createAudioTrack("abrak-audio", src)
            track = t
            val servers = ice.filter { it.urls.isNotEmpty() }.map {
                PeerConnection.IceServer.builder(it.urls).setUsername(it.username).setPassword(it.credential).createIceServer()
            }
            val config = PeerConnection.RTCConfiguration(servers).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            }
            val p = f.createPeerConnection(config, observer) ?: error("no peer connection")
            pc = p
            p.addTrack(t, listOf("abrak"))
            audio()?.let {
                savedAudioMode = it.mode
                it.mode = AudioManager.MODE_IN_COMMUNICATION
                it.registerAudioDeviceCallback(deviceWatch, android.os.Handler(android.os.Looper.getMainLooper()))
            }
            route()
        } catch (e: Throwable) {
            Log.w(TAG, "audio: ${e.message}")
            fail()
        }
    }

    private val observer = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
            scope.launch {
                when (state) {
                    PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> connected()
                    PeerConnection.IceConnectionState.FAILED -> fail()
                    else -> {}
                }
            }
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
        override fun onIceCandidate(c: IceCandidate) {
            val s = _state.value ?: return
            send(s.id, "ice", buildJsonObject {
                put("candidate", c.sdp)
                put("sdpMid", c.sdpMid)
                put("sdpMLineIndex", c.sdpMLineIndex)
            })
        }
        override fun onIceCandidatesRemoved(cs: Array<out IceCandidate>?) {}
        override fun onAddStream(stream: MediaStream?) {}
        override fun onRemoveStream(stream: MediaStream?) {}
        override fun onDataChannel(dc: DataChannel?) {}
        override fun onRenegotiationNeeded() {}
        override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {}
    }

    private fun connected() {
        val s = _state.value ?: return
        if (s.phase == CallPhase.CONNECTED || s.phase == CallPhase.ENDED) return
        connectTimeout?.cancel()
        _state.value = s.copy(phase = CallPhase.CONNECTED, connectedAt = SystemClock.elapsedRealtime())
    }

    private fun offerConstraints() = MediaConstraints().apply {
        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
    }

    private fun makeOffer() {
        val p = pc ?: return
        p.createOffer(object : SimpleSdp() {
            override fun onCreateSuccess(sdp: SessionDescription) {
                p.setLocalDescription(SimpleSdp(), sdp)
                val s = _state.value ?: return
                send(s.id, "offer", sdpJson(sdp))
            }
        }, offerConstraints())
    }

    private fun answerOffer(data: JsonElement) {
        val p = pc ?: return
        val offer = sdpFrom(data) ?: return
        p.setRemoteDescription(object : SimpleSdp() {
            override fun onSetSuccess() {
                scope.launch { remoteReady() }
                p.createAnswer(object : SimpleSdp() {
                    override fun onCreateSuccess(sdp: SessionDescription) {
                        p.setLocalDescription(SimpleSdp(), sdp)
                        val s = _state.value ?: return
                        send(s.id, "answer", sdpJson(sdp))
                    }
                }, offerConstraints())
            }
        }, offer)
    }

    private fun setRemote(data: JsonElement) {
        val p = pc ?: return
        val answer = sdpFrom(data) ?: return
        p.setRemoteDescription(object : SimpleSdp() {
            override fun onSetSuccess() {
                scope.launch { remoteReady() }
            }
        }, answer)
    }

    /** Candidates that came before the remote description go in now. */
    private fun remoteReady() {
        remoteSet = true
        val p = pc ?: return
        pendingIce.forEach { p.addIceCandidate(it) }
        pendingIce.clear()
    }

    private fun addIce(data: JsonElement) {
        val o = data as? JsonObject ?: return
        val c = runCatching {
            IceCandidate(
                o["sdpMid"]?.jsonPrimitive?.content.orEmpty(),
                o["sdpMLineIndex"]?.jsonPrimitive?.int ?: 0,
                o["candidate"]!!.jsonPrimitive.content,
            )
        }.getOrNull() ?: return
        if (remoteSet) pc?.addIceCandidate(c) else pendingIce += c
    }

    private fun sdpJson(sdp: SessionDescription) = buildJsonObject {
        put("type", sdp.type.canonicalForm())
        put("sdp", sdp.description)
    }

    private fun sdpFrom(data: JsonElement): SessionDescription? = runCatching {
        val o = data.jsonObject
        SessionDescription(
            SessionDescription.Type.fromCanonicalForm(o["type"]!!.jsonPrimitive.content),
            o["sdp"]!!.jsonPrimitive.content,
        )
    }.getOrNull()

    /** Answered but no audio path within 30 s (e.g. no relay and no direct route). */
    private fun armConnectTimeout() {
        connectTimeout?.cancel()
        connectTimeout = scope.launch {
            delay(30_000)
            if (_state.value?.phase == CallPhase.CONNECTING) fail()
        }
    }

    private fun fail() {
        val s = _state.value ?: return
        if (s.phase == CallPhase.ENDED) return
        send(s.id, "hangup", null)
        end("failed")
    }

    private fun send(callId: String, kind: String, data: JsonElement?) {
        val sig = signaling ?: return
        scope.launch {
            try {
                sig.signal(callId, kind, data)
            } catch (e: Exception) {
                Log.w(TAG, "signal $kind: ${e.message}")
                // The server forgot the call (410) or can't be reached while ringing.
                if (kind == "accept" || kind == "offer") end("failed")
            }
        }
    }

    private fun end(reason: String) {
        val s = _state.value ?: return
        if (s.phase == CallPhase.ENDED) return
        stopTones()
        connectTimeout?.cancel()
        _state.value = s.copy(phase = CallPhase.ENDED, endReason = reason)
        release()
    }

    private fun release() {
        runCatching { pc?.dispose() }
        runCatching { source?.dispose() }
        runCatching { factory?.dispose() }
        runCatching { adm?.release() }
        pc = null; source = null; track = null; factory = null; adm = null
        pendingIce.clear()
        audio()?.let {
            runCatching { it.unregisterAudioDeviceCallback(deviceWatch) }
            unroute(it)
            it.mode = savedAudioMode
        }
    }

    // ---- where the sound goes ----

    /** A headset plugged in or paired mid-call takes the sound over. */
    private val deviceWatch = object : android.media.AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out android.media.AudioDeviceInfo>?) = route()
        override fun onAudioDevicesRemoved(removed: Array<out android.media.AudioDeviceInfo>?) = route()
    }

    private var scoOn = false

    /**
     * Speaker if the speaker button is on; otherwise a Bluetooth headset,
     * then a wired one (or USB), then the earpiece.
     */
    private fun route() {
        val am = audio() ?: return
        if (pc == null) return
        val speaker = _state.value?.speaker == true
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            val devices = am.availableCommunicationDevices
            fun find(vararg types: Int): android.media.AudioDeviceInfo? = types.asList().firstNotNullOfOrNull { t -> devices.firstOrNull { it.type == t } }
            val target = if (speaker) find(android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
            else find(
                android.media.AudioDeviceInfo.TYPE_BLE_HEADSET,
                android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET,
                android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                android.media.AudioDeviceInfo.TYPE_USB_HEADSET,
                android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            )
            if (target != null) {
                if (am.communicationDevice?.id != target.id) runCatching { am.setCommunicationDevice(target) }
            } else am.clearCommunicationDevice()
            return
        }
        @Suppress("DEPRECATION")
        run {
            val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val bt = outs.any { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            val useBt = !speaker && bt && am.isBluetoothScoAvailableOffCall
            if (useBt && !scoOn) {
                runCatching { am.startBluetoothSco(); am.isBluetoothScoOn = true; scoOn = true }
            } else if (!useBt && scoOn) {
                runCatching { am.isBluetoothScoOn = false; am.stopBluetoothSco() }
                scoOn = false
            }
            // A wired headset needs nothing: off the speaker, Android picks it.
            am.isSpeakerphoneOn = speaker
        }
    }

    private fun unroute(am: AudioManager) {
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            runCatching { am.clearCommunicationDevice() }
        } else {
            @Suppress("DEPRECATION")
            run {
                if (scoOn) runCatching { am.isBluetoothScoOn = false; am.stopBluetoothSco() }
                am.isSpeakerphoneOn = false
            }
        }
        scoOn = false
    }

    // ---- sounds ----

    private fun audio(): AudioManager? = ctx?.getSystemService(AudioManager::class.java)

    /**
     * Volume key (or the "silence" action) while it rings: stop the ringtone
     * and vibration, like the phone's own calls. It keeps ringing silently.
     */
    fun silenceRinging() {
        if (_state.value?.phase != CallPhase.RINGING_IN) return
        stopTones()
    }

    private fun startRinging() {
        val c = ctx ?: return
        // Follow the phone's sound mode: silent = nothing, vibrate = vibrate only.
        val mode = audio()?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
        if (mode == AudioManager.RINGER_MODE_SILENT) return
        if (mode == AudioManager.RINGER_MODE_NORMAL) runCatching {
            ringtone = RingtoneManager.getRingtone(c, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))?.apply {
                audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build()
                if (android.os.Build.VERSION.SDK_INT >= 28) isLooping = true
                play()
            }
        }
        runCatching {
            c.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 700, 900), 0))
        }
        listenForSilence(c)
        // Also as a "phone call" to Android: volume/power silence it from anywhere.
        CallTelecom.ringing(c, _state.value?.peer.orEmpty())
    }

    /** Opens the app's call screen (set by each app), e.g. after answering from a headset. */
    var showCallScreen: (() -> Unit)? = null

    // ---- silencing the ring like a phone call, also from outside the call screen ----

    private var volumeKeys: android.media.session.MediaSession? = null
    private var screenOff: android.content.BroadcastReceiver? = null

    /**
     * While it rings: a volume key (through a media session that takes the
     * volume keys, wherever the user is) or the power button (the screen
     * going off) silences the ring, as with the phone's own calls.
     */
    private fun listenForSilence(c: Context) {
        runCatching {
            volumeKeys = android.media.session.MediaSession(c, "abrak-ring").apply {
                setPlaybackToRemote(object : android.media.VolumeProvider(VOLUME_CONTROL_RELATIVE, 10, 5) {
                    override fun onAdjustVolume(direction: Int) = silenceRinging()
                })
                setPlaybackState(
                    android.media.session.PlaybackState.Builder()
                        .setState(android.media.session.PlaybackState.STATE_PLAYING, 0, 1f).build(),
                )
                isActive = true
            }
        }
        runCatching {
            val r = object : android.content.BroadcastReceiver() {
                override fun onReceive(context: Context, intent: android.content.Intent) = silenceRinging()
            }
            c.registerReceiver(r, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF))
            screenOff = r
        }
    }

    private fun stopListeningForSilence() {
        runCatching { volumeKeys?.release() }
        volumeKeys = null
        screenOff?.let { r -> runCatching { ctx?.unregisterReceiver(r) } }
        screenOff = null
    }

    private fun startRingback() {
        runCatching {
            ringback = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 70).apply { startTone(ToneGenerator.TONE_SUP_RINGTONE) }
        }
    }

    private fun stopTones() {
        stopListeningForSilence()
        CallTelecom.stop()
        runCatching { ringtone?.stop() }
        ringtone = null
        runCatching { ringback?.stopTone(); ringback?.release() }
        ringback = null
        runCatching { ctx?.getSystemService(Vibrator::class.java)?.cancel() }
    }

    /** SdpObserver with nothing to do by default. */
    private open class SimpleSdp : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) { Log.w(TAG, "sdp create: $error") }
        override fun onSetFailure(error: String?) { Log.w(TAG, "sdp set: $error") }
    }
}
