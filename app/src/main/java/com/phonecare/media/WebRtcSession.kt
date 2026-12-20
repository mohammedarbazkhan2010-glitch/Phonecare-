package com.phonecare.media

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import org.webrtc.*

class WebRtcSession(
    private val context: Context,
    private val uid: String,
    private val deviceId: String,
    private val isCamera: Boolean,
    private val onEnded: () -> Unit = {}
) {
    private val eglBase = EglBase.create()
    private var peerConnection: PeerConnection? = null
    private var videoCapturer: VideoCapturer? = null
    private var videoSource: VideoSource? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoTrack: VideoTrack? = null
    private var signalListener: ListenerRegistration? = null
    private val handler = Handler(Looper.getMainLooper())

    private val db = FirebaseFirestore.getInstance()
    private val signalCol = db.collection("devices").document(uid)
        .collection("signals").document(deviceId).collection("msgs")

    private var offerSent = false
    private var answerReceived = false

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context)
                .createInitializationOptions()
        )
    }

    fun start() {
        val factory = PeerConnectionFactory.builder()
            .setOptions(PeerConnectionFactory.Options())
            .createPeerConnectionFactory()

        val iceServers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer()
        )

        val config = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }

        peerConnection = factory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate?) {
                candidate ?: return
                pushSignal(mapOf(
                    "type" to "candidate",
                    "sdpMid" to candidate.sdpMid,
                    "sdpMLineIndex" to candidate.sdpMLineIndex,
                    "candidate" to candidate.sdp
                ))
            }
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
            override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                if (state == PeerConnection.IceConnectionState.DISCONNECTED ||
                    state == PeerConnection.IceConnectionState.FAILED ||
                    state == PeerConnection.IceConnectionState.CLOSED
                ) { stop() }
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
            override fun onAddStream(stream: MediaStream?) {}
            override fun onRemoveStream(stream: MediaStream?) {}
            override fun onDataChannel(channel: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {}
        })

        // Audio track
        val audioConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
        }
        audioSource = factory.createAudioSource(audioConstraints)
        audioTrack = factory.createAudioTrack("audio0", audioSource)
        peerConnection?.addTrack(audioTrack)

        // Video track
        if (isCamera) {
            videoCapturer = createCameraCapturer()
            videoSource = factory.createVideoSource(false)
            val surfaceHelper = SurfaceTextureHelper.create("CaptureThread", eglBase.eglBaseContext)
            videoCapturer?.initialize(surfaceHelper, context, videoSource!!.capturerObserver)
            videoCapturer?.startCapture(1280, 720, 30)

            videoTrack = factory.createVideoTrack("video0", videoSource)
            peerConnection?.addTrack(videoTrack)
        }

        // Listen for web signals FIRST
        listenForWebSignals()

        // Delay creating offer slightly so browser is listening
        handler.postDelayed({ createAndSendOffer() }, 1500)
    }

    private fun createAndSendOffer() {
        if (offerSent) return
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
        }
        peerConnection?.createOffer(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription?) {
                desc ?: return
                peerConnection?.setLocalDescription(object : SdpObserver {
                    override fun onCreateSuccess(p0: SessionDescription?) {}
                    override fun onSetSuccess() {
                        offerSent = true
                        pushSignal(mapOf("type" to "offer", "sdp" to desc.description))
                    }
                    override fun onCreateFailure(p0: String?) {}
                    override fun onSetFailure(p0: String?) {}
                }, desc)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(p0: String?) {}
            override fun onSetFailure(p0: String?) {}
        }, constraints)
    }

    private fun listenForWebSignals() {
        signalListener = signalCol.addSnapshotListener { snaps, _ ->
            snaps?.documentChanges?.forEach { change ->
                val d = change.document.data
                when (d["type"]) {
                    "answer" -> {
                        if (answerReceived) return@forEach
                        val sdp = d["sdp"] as? String ?: return@forEach
                        answerReceived = true
                        peerConnection?.setRemoteDescription(
                            object : SdpObserver {
                                override fun onCreateSuccess(p0: SessionDescription?) {}
                                override fun onSetSuccess() {}
                                override fun onCreateFailure(p0: String?) {}
                                override fun onSetFailure(p0: String?) {}
                            },
                            SessionDescription(SessionDescription.Type.ANSWER, sdp)
                        )
                    }
                    "candidate" -> {
                        val cand = d["candidate"] as? String ?: return@forEach
                        if (offerSent) {
                            peerConnection?.addIceCandidate(
                                IceCandidate(
                                    d["sdpMid"] as? String,
                                    (d["sdpMLineIndex"] as? Long)?.toInt() ?: 0,
                                    cand
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    private fun createCameraCapturer(): VideoCapturer {
        val enumerator = Camera2Enumerator(context)
        val name = enumerator.deviceNames.firstOrNull { enumerator.isBackFacing(it) }
            ?: enumerator.deviceNames.first()
        return enumerator.createCapturer(name, null)
    }

    private fun pushSignal(data: Map<String, Any?>) {
        val msg = data + mapOf("from" to "android", "ts" to System.currentTimeMillis())
        signalCol.add(msg)
    }

    fun stop() {
        try { signalListener?.remove() } catch (_: Exception) {}
        try { videoCapturer?.stopCapture() } catch (_: Exception) {}
        try { videoCapturer?.dispose() } catch (_: Exception) {}
        try { videoSource?.dispose() } catch (_: Exception) {}
        try { audioSource?.dispose() } catch (_: Exception) {}
        try { peerConnection?.close() } catch (_: Exception) {}
        try { eglBase.release() } catch (_: Exception) {}
        peerConnection = null
        onEnded()
    }
}
