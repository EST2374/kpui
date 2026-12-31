package dev.kpui.examples.android

import android.annotation.TargetApi
import android.bluetooth.BluetoothDevice
import android.os.Build
import android.os.OutcomeReceiver
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.CallEndpointException
import android.telecom.InCallService
import dev.kpui.examples.apps.phone.AudioRoute
import dev.kpui.examples.apps.phone.AudioRouteKind
import dev.kpui.examples.apps.phone.CallModel

/**
 * Where the phone plays its calls (APPS-ROADMAP.md, T5): the phone at the ear, its loudspeaker,
 * headphones on a cable and every Bluetooth device, told to the call screen as [AudioRoute]s
 * and chosen from there.
 *
 * Android 14 and later hand the places over as [CallEndpoint]s, each with the name its owner
 * knows it by. Before that, and until the first of them arrive, they are read from the
 * [CallAudioState], which names a Bluetooth device only to an app that may see nearby devices;
 * without that it is "Bluetooth".
 */
internal object CallAudio {
    private const val EARPIECE = "earpiece"
    private const val WIRED = "wired"
    private const val SPEAKER = "speaker"
    private const val BLUETOOTH = "bt"

    /** [KpuiInCallService] was told the places calls can be heard at. */
    fun available(endpoints: List<CallEndpoint>) {
        if (Build.VERSION.SDK_INT >= 34) Endpoints.all = endpoints
    }

    /** [KpuiInCallService] was told where calls are heard now. */
    fun current(endpoint: CallEndpoint) {
        if (Build.VERSION.SDK_INT >= 34) Endpoints.current = endpoint
    }

    /** The service is gone, and what it was told with it. */
    fun forget() {
        if (Build.VERSION.SDK_INT >= 34) {
            Endpoints.all = emptyList()
            Endpoints.current = null
        }
    }

    /** Writes the places and the one in use into [model]. */
    fun report(service: InCallService?, model: CallModel) {
        if (service == null) return
        if (Build.VERSION.SDK_INT >= 34 && Endpoints.all.isNotEmpty()) {
            val routes = Endpoints.all.map { Endpoints.routeOf(it) }.sortedBy { it.kind.ordinal.let { kind -> ORDER[kind] } }
            val current = (Endpoints.current ?: service.currentCallEndpoint as CallEndpoint?)?.identifier?.toString()
            model.showAudio(routes, routes.firstOrNull { it.id == current })
            return
        }
        val state = service.callAudioState ?: return
        val routes = routesOf(state)
        val current = when (state.route) {
            CallAudioState.ROUTE_SPEAKER -> SPEAKER
            CallAudioState.ROUTE_WIRED_HEADSET -> WIRED
            CallAudioState.ROUTE_EARPIECE -> EARPIECE
            CallAudioState.ROUTE_BLUETOOTH -> {
                val active = if (Build.VERSION.SDK_INT >= 28) state.activeBluetoothDevice else null
                if (active != null) idOf(active) else routes.firstOrNull { it.kind == AudioRouteKind.Bluetooth }?.id
            }
            else -> null
        }
        model.showAudio(routes, routes.firstOrNull { it.id == current })
    }

    /**
     * Plays the calls at [route]. [onRefused] runs when the phone says no, or no longer knows
     * the place, so that the screen shows where the call really is.
     */
    fun choose(service: InCallService?, route: AudioRoute, onRefused: () -> Unit) {
        if (service == null) return
        if (Build.VERSION.SDK_INT >= 34 && Endpoints.all.isNotEmpty()) {
            Endpoints.choose(service, route, onRefused)
            return
        }
        @Suppress("DEPRECATION") // The only way before Android 14, and still honoured after.
        when (route.kind) {
            AudioRouteKind.Earpiece -> service.setAudioRoute(CallAudioState.ROUTE_EARPIECE)
            AudioRouteKind.Wired -> service.setAudioRoute(CallAudioState.ROUTE_WIRED_HEADSET)
            AudioRouteKind.Speaker -> service.setAudioRoute(CallAudioState.ROUTE_SPEAKER)
            AudioRouteKind.Bluetooth, AudioRouteKind.Other -> {
                val device = if (Build.VERSION.SDK_INT >= 28) {
                    service.callAudioState?.supportedBluetoothDevices?.firstOrNull { idOf(it) == route.id }
                } else {
                    null
                }
                if (device != null && Build.VERSION.SDK_INT >= 28) service.requestBluetoothAudio(device) else service.setAudioRoute(CallAudioState.ROUTE_BLUETOOTH)
            }
        }
    }

    private fun routesOf(state: CallAudioState): List<AudioRoute> {
        val mask = state.supportedRouteMask
        val routes = ArrayList<AudioRoute>()
        // With headphones on a cable the phone's own earpiece is not offered.
        if (mask and CallAudioState.ROUTE_WIRED_HEADSET != 0) {
            routes += AudioRoute(WIRED, AudioRouteKind.Wired)
        } else if (mask and CallAudioState.ROUTE_EARPIECE != 0) {
            routes += AudioRoute(EARPIECE, AudioRouteKind.Earpiece)
        }
        if (mask and CallAudioState.ROUTE_BLUETOOTH != 0) {
            val devices = if (Build.VERSION.SDK_INT >= 28) state.supportedBluetoothDevices else emptyList()
            if (devices.isEmpty()) {
                routes += AudioRoute(BLUETOOTH, AudioRouteKind.Bluetooth)
            } else {
                for (device in devices) routes += AudioRoute(idOf(device), AudioRouteKind.Bluetooth, nameOf(device))
            }
        }
        if (mask and CallAudioState.ROUTE_SPEAKER != 0) routes += AudioRoute(SPEAKER, AudioRouteKind.Speaker)
        return routes
    }

    private fun idOf(device: BluetoothDevice): String = "$BLUETOOTH:${device.address}"

    private fun nameOf(device: BluetoothDevice): String = try {
        device.name.orEmpty()
    } catch (e: SecurityException) {
        // Not allowed to see nearby devices: it is still one to choose, without its name.
        ""
    }

    // The order of the list: at the ear, on the cable, Bluetooth, the loudspeaker, the rest.
    private val ORDER = IntArray(AudioRouteKind.entries.size).also {
        it[AudioRouteKind.Earpiece.ordinal] = 0
        it[AudioRouteKind.Wired.ordinal] = 1
        it[AudioRouteKind.Bluetooth.ordinal] = 2
        it[AudioRouteKind.Speaker.ordinal] = 3
        it[AudioRouteKind.Other.ordinal] = 4
    }

    /** Apart, so that a phone before Android 14 never loads a class it does not have. */
    @TargetApi(34)
    private object Endpoints {
        var all: List<CallEndpoint> = emptyList()
        var current: CallEndpoint? = null

        fun routeOf(endpoint: CallEndpoint): AudioRoute {
            val kind = when (endpoint.endpointType) {
                CallEndpoint.TYPE_EARPIECE -> AudioRouteKind.Earpiece
                CallEndpoint.TYPE_SPEAKER -> AudioRouteKind.Speaker
                CallEndpoint.TYPE_WIRED_HEADSET -> AudioRouteKind.Wired
                CallEndpoint.TYPE_BLUETOOTH -> AudioRouteKind.Bluetooth
                else -> AudioRouteKind.Other
            }
            return AudioRoute(endpoint.identifier.toString(), kind, endpoint.endpointName.toString())
        }

        fun choose(service: InCallService, route: AudioRoute, onRefused: () -> Unit) {
            val endpoint = all.firstOrNull { it.identifier.toString() == route.id }
            if (endpoint == null) {
                onRefused()
                return
            }
            service.requestCallEndpointChange(
                endpoint, service.mainExecutor,
                object : OutcomeReceiver<Void, CallEndpointException> {
                    // Telecom tells the new place through the service, as every change.
                    override fun onResult(result: Void?) {}

                    override fun onError(error: CallEndpointException) = onRefused()
                },
            )
        }
    }
}
