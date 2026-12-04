package com.tracknest.app

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember

class MainActivity : ComponentActivity() {
    private val vm: StudioViewModel by viewModels()
    private val audio by lazy { getSystemService(AudioManager::class.java) }

    private val pickAudio = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importAudio) }
    private val backupTo = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let(vm::backupProjects) }
    private val restoreFrom = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::restoreProjects) }
    private val micRequest =registerForActivityResult(ActivityResultContracts.RequestPermission()) { vm.setMic(it) }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = reportRoute()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = reportRoute()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Debug-only native DSP self-check; result visible via `adb logcat -s TrackNest`.
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) Thread { android.util.Log.i("TrackNest", "dspSelfTest=" + EngineBridge.dspSelfTest()) }.start()
        val granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        vm.setMic(granted)
        if (!granted) micRequest.launch(Manifest.permission.RECORD_AUDIO)
        setContent {
            TrackNestTheme {
                val host = remember { SnackbarHostState() }
                LaunchedEffect(vm.message) {
                    vm.message?.let { host.showSnackbar(it); vm.clearMessage() }
                }
                Surface(color = MaterialTheme.colorScheme.background) {
                    if (vm.project == null) ProjectsScreen(
                        vm, host,
                        onBackup = { backupTo.launch("TrackNest-backup-${java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())}.zip") },
                        onRestore = { restoreFrom.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) },
                    ) else StudioScreen(vm, host) { pickAudio.launch(arrayOf("audio/*")) }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        reportRoute() // set the route before the engine starts so the right calibration is applied
        vm.onResume()
        audio.registerAudioDeviceCallback(deviceCallback, null)
    }

    override fun onPause() {
        audio.unregisterAudioDeviceCallback(deviceCallback)
        vm.onPause()
        super.onPause()
    }

    private fun reportRoute() {
        val outs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val types = outs.map { it.type }
        val route = when {
            types.any { it in BLUETOOTH } -> Route.BLUETOOTH
            types.any { it in WIRED } -> Route.WIRED
            else -> Route.SPEAKER
        }
        vm.onOutputDevices(outs.map { it.id }.toSet(), route)
    }

    private companion object {
        val BLUETOOTH = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, // BLE types exist on API 31+ only; never reported earlier
        )
        val WIRED = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE,
        )
    }
}
